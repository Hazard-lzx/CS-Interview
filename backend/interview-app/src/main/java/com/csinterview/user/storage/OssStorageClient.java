package com.csinterview.user.storage;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.PutObjectRequest;
import com.csinterview.common.exception.BizException;
import com.csinterview.common.result.ErrorCode;
import com.csinterview.user.config.OssProperties;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

/**
 * 阿里云 OSS 客户端
 *
 * <p>endpoint 形如 https://oss-cn-beijing.aliyuncs.com，对象 URL 直接用
 * https://{bucket}.{endpoint-host}/{key} 公网地址；删除按 key 操作。</p>
 */
@Slf4j
@Component
public class OssStorageClient {

    private final OssProperties properties;
    private final OSS oss;

    public OssStorageClient(OssProperties properties) {
        this.properties = properties;
        this.oss = properties.isConfigured()
                ? new OSSClientBuilder().build(properties.getEndpoint(),
                        properties.getAccessKeyId(), properties.getAccessKeySecret())
                : null;
        if (this.oss == null) {
            log.warn("OSS 未配置（OSS_ENDPOINT/OSS_ACCESS_KEY_ID/OSS_ACCESS_KEY_SECRET/OSS_BUCKET），简历上传不可用");
        }
    }

    /** 上传简历文件，返回公网对象 URL */
    public String upload(String key, byte[] bytes, String contentType) {
        requireConfigured();
        try {
            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentLength(bytes.length);
            metadata.setContentType(contentType);
            oss.putObject(new PutObjectRequest(properties.getBucketName(), key,
                    new ByteArrayInputStream(bytes), metadata));
            return publicUrl(key);
        } catch (Exception e) {
            log.error("OSS 上传失败 key={}: {}", key, e.getMessage());
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "简历文件上传失败，请稍后重试");
        }
    }

    /** 删除对象（删除简历时一并清理）；失败仅告警不阻断删除 */
    public void delete(String url) {
        if (oss == null || url == null || url.isBlank()) {
            return;
        }
        try {
            String key = urlToKey(url);
            if (key != null) {
                oss.deleteObject(properties.getBucketName(), key);
            }
        } catch (Exception e) {
            log.warn("OSS 对象删除失败（不阻断）: {}", e.getMessage());
        }
    }

    /** 下载原始文件（重新解析用） */
    public byte[] download(String url) {
        requireConfigured();
        String key = urlToKey(url);
        if (key == null) {
            throw new BizException(ErrorCode.BAD_REQUEST.getCode(), "原始文件地址无效");
        }
        try (OSSObject object = oss.getObject(properties.getBucketName(), key);
             InputStream in = object.getObjectContent()) {
            return in.readAllBytes();
        } catch (Exception e) {
            log.error("OSS 下载失败 key={}: {}", key, e.getMessage());
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(), "原始简历文件读取失败，请重新上传");
        }
    }

    private void requireConfigured() {
        if (oss == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR.getCode(),
                    "简历存储未配置，请联系管理员设置 OSS 环境变量");
        }
    }

    private String publicUrl(String key) {
        String endpoint = properties.getEndpoint().replaceFirst("^https?://", "");
        return "https://" + properties.getBucketName() + "." + endpoint + "/" + key;
    }

    private String urlToKey(String url) {
        String prefix = "/" + properties.getDir() + "/";
        int idx = url.indexOf(prefix);
        return idx < 0 ? null : url.substring(idx + 1);
    }

    @PreDestroy
    public void close() {
        if (oss != null) {
            oss.shutdown();
        }
    }
}
