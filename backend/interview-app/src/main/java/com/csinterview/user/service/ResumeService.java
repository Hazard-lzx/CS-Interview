package com.csinterview.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.user.dto.ResumeParseResultDTO;
import com.csinterview.common.pojo.user.dto.ResumeUpdateDTO;
import com.csinterview.common.pojo.user.entity.Resume;
import com.csinterview.common.pojo.user.vo.ActiveResumeVO;
import com.csinterview.common.pojo.user.vo.ResumeVO;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.common.util.JsonUtils;
import com.csinterview.user.config.OssProperties;
import com.csinterview.user.mapper.ResumeMapper;
import com.csinterview.user.messaging.ResumeParseProducer;
import com.csinterview.user.storage.OssStorageClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 简历管理：上传（OSS + MD5 去重 + 文本提取 + Kafka 解析）/ 列表 / 详情 /
 * 修正 / 激活 / 删除 + 解析结果回调 + 生效简历内部查询。
 *
 * <p>解析状态机：0 待解析 →（ai-service 回调）→ 1 完成 / 2 失败；
 * 修正仅允许在 1 之后，修正结果即时生效于组卷。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeService {

    private static final long MAX_TEXT_BYTES = 60_000; // 提取文本上限（防 LLM prompt 爆炸）

    private final ResumeMapper resumeMapper;
    private final OssStorageClient ossClient;
    private final OssProperties ossProperties;
    private final ResumeTextExtractor textExtractor;
    private final ResumeParseProducer parseProducer;
    private final ObjectMapper objectMapper;

    @Value("${resume.max-size-mb:10}")
    private int maxSizeMb;

    /** 上传：校验 → 提取文本 → OSS → 落库 → 发 Kafka；MD5 去重幂等返回已有记录 */
    @Transactional(rollbackFor = Exception.class)
    public ResumeVO upload(long userId, String fileName, String contentType, byte[] bytes) {
        validate(fileName, bytes);

        String fileHash = md5(bytes);
        Resume exists = resumeMapper.selectOne(new LambdaQueryWrapper<Resume>()
                .eq(Resume::getUserId, userId).eq(Resume::getFileHash, fileHash)
                .orderByDesc(Resume::getId).last("LIMIT 1"));
        if (exists != null) {
            // 去重幂等：上次解析失败则重新触发解析，否则直接返回已有记录
            if (exists.getParseStatus() == Resume.PARSE_FAILED) {
                triggerParse(exists, bytes);
                return toVO(exists, false);
            }
            return toVO(exists, false);
        }

        String text = textExtractor.normalize(textExtractor.extract(fileName, bytes));
        if (text.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "无法从文件中提取文本（可能是扫描件）");
        }
        if (ResumeTextExtractor.utf8Length(text) > MAX_TEXT_BYTES) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "简历文本过长，请精简后重试");
        }

        String ext = fileName.substring(fileName.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        String key = ossProperties.getDir() + "/" + userId + "/" + fileHash + ext;
        String ossUrl = ossClient.upload(key, bytes, contentType);

        Resume resume = new Resume();
        resume.setUserId(userId);
        resume.setFileName(fileName);
        resume.setOssUrl(ossUrl);
        resume.setFileHash(fileHash);
        resume.setParseStatus(Resume.PARSE_PENDING);
        resume.setIsActive(hasActive(userId) ? 0 : 1);
        resumeMapper.insert(resume);

        triggerParse(resume, text);
        return toVO(resume, false);
    }

    /** 用户简历列表（含解析状态，不含解析内容） */
    public List<ResumeVO> list(long userId) {
        return resumeMapper.selectList(new LambdaQueryWrapper<Resume>()
                        .eq(Resume::getUserId, userId).orderByDesc(Resume::getId))
                .stream().map(r -> toVO(r, false)).toList();
    }

    /** 解析详情（技能标签/项目摘要） */
    public ResumeVO detail(long userId, long resumeId) {
        return toVO(requireOwned(userId, resumeId), true);
    }

    /** 修正解析结果（仅已解析成功的简历），修正后生效于组卷 */
    public ResumeVO update(long userId, long resumeId, ResumeUpdateDTO dto) {
        Resume resume = requireOwned(userId, resumeId);
        if (resume.getParseStatus() != Resume.PARSE_DONE) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "简历尚未解析完成，无法修正");
        }
        Map<String, Object> content = parseContent(dto.getContent());
        resume.setParsedContent(JsonUtils.toJson(content));
        resumeMapper.updateById(resume);
        return toVO(resume, true);
    }

    /** 重新解析：从 OSS 取回原始文件，重新提取文本并投递解析任务（覆盖当前解析结果） */
    public ResumeVO reparse(long userId, long resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        if (resume.getParseStatus() == Resume.PARSE_PENDING) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "简历正在解析中，请稍候");
        }
        if (resume.getOssUrl() == null || resume.getOssUrl().isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "原始简历文件不存在，请重新上传");
        }
        byte[] bytes = ossClient.download(resume.getOssUrl());
        String text = textExtractor.normalize(textExtractor.extract(resume.getFileName(), bytes));
        if (text.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "无法从文件中提取文本（可能是扫描件）");
        }
        resumeMapper.update(new LambdaUpdateWrapper<Resume>().eq(Resume::getId, resume.getId())
                .set(Resume::getParseStatus, Resume.PARSE_PENDING)
                .set(Resume::getErrorMsg, null));
        resume.setParseStatus(Resume.PARSE_PENDING);
        resume.setErrorMsg(null);
        triggerParse(resume, text);
        return toVO(resume, false);
    }

    /** 设为当前生效简历（同用户互斥） */
    @Transactional(rollbackFor = Exception.class)
    public ResumeVO activate(long userId, long resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        resumeMapper.selectList(new LambdaQueryWrapper<Resume>().eq(Resume::getUserId, userId))
                .forEach(r -> {
                    if (!r.getId().equals(resumeId) && r.getIsActive() == 1) {
                        Resume update = new Resume();
                        update.setId(r.getId());
                        update.setIsActive(0);
                        resumeMapper.updateById(update);
                    }
                });
        if (resume.getIsActive() != 1) {
            Resume update = new Resume();
            update.setId(resumeId);
            update.setIsActive(1);
            resumeMapper.updateById(update);
            resume.setIsActive(1);
        }
        return toVO(resume, false);
    }

    /** 删除（OSS 对象一并清理；不自动转移生效标记） */
    public void delete(long userId, long resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        resumeMapper.deleteById(resumeId);
        ossClient.delete(resume.getOssUrl());
        log.info("resume deleted, resumeId={} userId={}", resumeId, userId);
    }

    /** ai-service 解析结果回调：status=1 落内容 / status=2 落错误 */
    public void applyParseResult(ResumeParseResultDTO dto) {
        Resume resume = resumeMapper.selectById(dto.getResumeId());
        if (resume == null || (dto.getUserId() != null && !resume.getUserId().equals(dto.getUserId()))) {
            log.warn("resume parse callback skipped, resumeId={} not found or user mismatch", dto.getResumeId());
            return;
        }
        if (dto.getStatus() != null && dto.getStatus() == Resume.PARSE_DONE) {
            Map<String, Object> content = parseContent(dto.getContent());
            // UpdateWrapper 显式 set：updateById 会忽略 null 字段，无法清掉上次失败残留的 error_msg
            resumeMapper.update(new LambdaUpdateWrapper<Resume>().eq(Resume::getId, resume.getId())
                    .set(Resume::getParseStatus, Resume.PARSE_DONE)
                    .set(Resume::getParsedContent, JsonUtils.toJson(content))
                    .set(Resume::getErrorMsg, null));
        } else {
            Resume update = new Resume();
            update.setId(resume.getId());
            update.setParseStatus(Resume.PARSE_FAILED);
            update.setErrorMsg(dto.getError() == null ? "解析失败" : dto.getError().substring(0, Math.min(255, dto.getError().length())));
            resumeMapper.updateById(update);
        }
        log.info("resume parse result applied, resumeId={} status={}", dto.getResumeId(),
                dto.getStatus() != null && dto.getStatus() == Resume.PARSE_DONE ? Resume.PARSE_DONE : Resume.PARSE_FAILED);
    }

    /** 生效简历解析结果（interview 组卷加权与项目面注入用），无则 data=null */
    public ActiveResumeVO activeResume(long userId) {
        Resume resume = resumeMapper.selectOne(new LambdaQueryWrapper<Resume>()
                .eq(Resume::getUserId, userId).eq(Resume::getIsActive, 1)
                .eq(Resume::getParseStatus, Resume.PARSE_DONE)
                .orderByDesc(Resume::getId).last("LIMIT 1"));
        if (resume == null) {
            return null;
        }
        ActiveResumeVO vo = new ActiveResumeVO();
        vo.setResumeId(resume.getId());
        vo.setContent(resume.getParsedContent());
        return vo;
    }

    /* ---------------- 内部方法 ---------------- */

    private void triggerParse(Resume resume, String text) {
        try {
            parseProducer.sendResumeParse(resume.getId(), resume.getUserId(), resume.getFileName(), text);
            // 发送失败则置失败态，避免停留在「解析中」
        } catch (Exception e) {
            Resume update = new Resume();
            update.setId(resume.getId());
            update.setParseStatus(Resume.PARSE_FAILED);
            update.setErrorMsg("解析请求发送失败，请重新上传");
            resumeMapper.updateById(update);
            resume.setParseStatus(Resume.PARSE_FAILED);
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "解析请求发送失败，请稍后重试");
        }
    }

    /** 上传去重时对已有失败记录重触发：需重新提取文本（旧文本未持久化） */
    private void triggerParse(Resume resume, byte[] bytes) {
        String text = textExtractor.normalize(textExtractor.extract(resume.getFileName(), bytes));
        if (text.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "无法从文件中提取文本（可能是扫描件）");
        }
        // UpdateWrapper 显式 set：updateById 忽略 null 字段，无法清掉上次失败的 error_msg
        resumeMapper.update(new LambdaUpdateWrapper<Resume>().eq(Resume::getId, resume.getId())
                .set(Resume::getParseStatus, Resume.PARSE_PENDING)
                .set(Resume::getErrorMsg, null));
        resume.setParseStatus(Resume.PARSE_PENDING);
        resume.setErrorMsg(null);
        triggerParse(resume, text);
    }

    private boolean hasActive(long userId) {
        return resumeMapper.selectCount(new LambdaQueryWrapper<Resume>()
                .eq(Resume::getUserId, userId).eq(Resume::getIsActive, 1)) > 0;
    }

    private Resume requireOwned(long userId, long resumeId) {
        Resume resume = resumeMapper.selectById(resumeId);
        if (resume == null || !resume.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return resume;
    }

    private void validate(String fileName, byte[] bytes) {
        if (fileName == null
                || !(fileName.toLowerCase(Locale.ROOT).endsWith(".pdf")
                        || fileName.toLowerCase(Locale.ROOT).endsWith(".docx"))) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "仅支持 PDF/DOCX 格式简历");
        }
        long maxBytes = (long) maxSizeMb * 1024 * 1024;
        if (bytes == null || bytes.length == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "文件内容为空");
        }
        if (bytes.length > maxBytes) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "文件大小不能超过 " + maxSizeMb + "MB");
        }
    }

    /** 校验解析内容结构：{skills:[], projects:[], education:{}}（容缺省键） */
    private Map<String, Object> parseContent(String content) {
        Map<String, Object> parsed;
        try {
            parsed = objectMapper.readValue(content, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "解析结果不是合法 JSON");
        }
        if (!(parsed.get("skills") instanceof List) || ((List<?>) parsed.get("skills")).isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "skills 不能为空");
        }
        if (parsed.get("projects") != null && !(parsed.get("projects") instanceof List)) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "projects 必须为数组");
        }
        return parsed;
    }

    private ResumeVO toVO(Resume resume, boolean withContent) {
        ResumeVO vo = new ResumeVO();
        vo.setResumeId(resume.getId());
        vo.setFileName(resume.getFileName());
        vo.setFileUrl(resume.getOssUrl());
        vo.setParseStatus(resume.getParseStatus());
        vo.setIsActive(resume.getIsActive());
        vo.setErrorMsg(resume.getErrorMsg());
        vo.setCreatedAt(resume.getCreatedAt());
        if (withContent) {
            vo.setParsedContent(resume.getParsedContent());
        }
        return vo;
    }

    private String md5(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "文件摘要计算失败");
        }
    }

}
