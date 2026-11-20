package com.csinterview.user.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/**
 * 简历文本提取（M11，Java 侧决策）：PDFBox（PDF）/ POI（DOCX）→ 纯文本。
 *
 * <p>提取在 Kafka 生产前同步完成，ai-service 只消费纯文本（payload 带 text），
 * 不碰文件格式、无需下载文件。</p>
 */
@Component
public class ResumeTextExtractor {

    /** PDF/DOCX 提取 */
    public String extract(String fileName, byte[] bytes) {
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".pdf")) {
            return extractPdf(bytes);
        }
        if (lower.endsWith(".docx")) {
            return extractDocx(bytes);
        }
        throw new IllegalArgumentException("不支持的文件类型，仅支持 PDF/DOCX");
    }

    private String extractPdf(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(doc);
        } catch (Exception e) {
            throw new IllegalStateException("PDF 文本提取失败: " + e.getMessage(), e);
        }
    }

    private String extractDocx(byte[] bytes) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            return extractor.getText();
        } catch (Exception e) {
            throw new IllegalStateException("DOCX 文本提取失败: " + e.getMessage(), e);
        }
    }

    /** UTF-8 空白规整（去 BOM、压缩连续空白），便于 LLM 消费 */
    public String normalize(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace("\uFEFF", "").replaceAll("[ \\t]+", " ");
        // 行间空白保留换行，行首尾去空格
        StringBuilder sb = new StringBuilder();
        for (String line : t.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                sb.append(trimmed).append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    public static int utf8Length(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
