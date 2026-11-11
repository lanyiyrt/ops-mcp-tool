package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LegalBasisSearchProperties;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class LegalDocumentTextExtractorTest {
    private final LegalDocumentTextExtractor extractor =
        new LegalDocumentTextExtractor(new LegalBasisSearchProperties());

    @Test
    void extractsTextFromDocx(CapturedOutput capturedOutput) throws Exception {
        byte[] document;
        try (XWPFDocument docx = new XWPFDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            docx.createParagraph().createRun().setText("第一条 应当及时披露。");
            docx.write(output);
            document = output.toByteArray();
        }

        String text = extractor.extract("测试规则.docx", document);

        assertThat(text).contains("第一条", "应当及时披露");
        assertThat(capturedOutput)
            .contains("法规文件解析调用前")
            .contains("fileName=测试规则.docx")
            .contains("法规文件解析调用后")
            .contains("textChars=")
            .contains("durationMs=");
    }

    @Test
    void extractsTextFromPdf(CapturedOutput capturedOutput) throws Exception {
        byte[] document;
        try (PDDocument pdf = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(72, 720);
                content.showText("Article 1 Disclosure is required.");
                content.endText();
            }
            pdf.save(output);
            document = output.toByteArray();
        }

        String text = extractor.extract("rule.pdf", document);

        assertThat(text).contains("Article 1", "Disclosure is required");
        assertThat(capturedOutput)
            .contains("法规文件解析调用前")
            .contains("fileName=rule.pdf")
            .contains("法规文件解析调用后")
            .contains("durationMs=");
    }
}
