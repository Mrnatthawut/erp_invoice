package com.businessflow.report.api;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class PdfDocumentFactory {
    public byte[] simpleDocument(String title, List<String> lines) {
        List<String> safeLines = new ArrayList<>();
        safeLines.add(title);
        safeLines.add("Generated at " + Instant.now());
        safeLines.add("");
        safeLines.addAll(lines.stream().limit(42).toList());

        StringBuilder content = new StringBuilder();
        content.append("BT\n/F1 16 Tf\n50 790 Td\n(")
                .append(escapeText(title)).append(") Tj\n");
        content.append("/F1 9 Tf\n0 -22 Td\n(Generated at ")
                .append(escapeText(Instant.now().toString())).append(") Tj\n");
        content.append("/F1 10 Tf\n");
        int y = 0;
        for (String line : safeLines.stream().skip(2).toList()) {
            if (y++ > 0) {
                content.append("0 -15 Td\n");
            } else {
                content.append("0 -22 Td\n");
            }
            content.append("(").append(escapeText(line)).append(") Tj\n");
        }
        content.append("ET\n");
        byte[] stream = content.toString().getBytes(StandardCharsets.ISO_8859_1);

        List<byte[]> objects = List.of(
                ascii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"),
                ascii("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n"),
                ascii("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n"),
                ascii("4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"),
                ascii("5 0 obj\n<< /Length " + stream.length + " >>\nstream\n" + content + "endstream\nendobj\n")
        );

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        write(out, ascii("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n"));
        for (byte[] object : objects) {
            offsets.add(out.size());
            write(out, object);
        }
        int xref = out.size();
        write(out, ascii("xref\n0 " + (objects.size() + 1) + "\n"));
        write(out, ascii("0000000000 65535 f \n"));
        for (Integer offset : offsets) {
            write(out, ascii(String.format("%010d 00000 n \n", offset)));
        }
        write(out, ascii("trailer\n<< /Size " + (objects.size() + 1) + " /Root 1 0 R >>\n"));
        write(out, ascii("startxref\n" + xref + "\n%%EOF\n"));
        return out.toByteArray();
    }

    private String escapeText(String value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '(' || ch == ')' || ch == '\\') {
                builder.append('\\').append(ch);
            } else if (ch >= 32 && ch <= 126) {
                builder.append(ch);
            } else {
                builder.append('?');
            }
        }
        return builder.toString();
    }

    private byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }

    private void write(ByteArrayOutputStream out, byte[] bytes) {
        out.write(bytes, 0, bytes.length);
    }
}
