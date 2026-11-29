package de.spraener.prjxp.chuno.docs.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

/**
 * Erzeugt PDFs zur Laufzeit in einem Temp-Verzeichnis (keine Binärdateien im Repo).
 * Alle Methoden sind package-private, da sie nur von den Tests im selben Paket genutzt werden.
 */
class TestPdfFactory {

    /** Erzeugt ein PDF mit einer Seite und dem gegebenen Text (eine Zeile pro {@code showText}). */
    static File createTextPdf(File dir, String text) throws IOException {
        return createPdf(dir, List.of(text));
    }

    /** Erzeugt ein PDF mit den gegebenen Seitentexten (ein Eintrag = eine Seite, Zeilen via {@code \n}). */
    static File createPdf(File dir, List<String> pageTexts) throws IOException {
        File file = new File(dir, "test-" + System.nanoTime() + ".pdf");
        try (PDDocument document = new PDDocument()) {
            for (String pageText : pageTexts) {
                PDPage page = new PDPage(PDRectangle.A4);
                document.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                    cs.newLineAtOffset(50, 800);
                    for (String line : pageText.split("\n", -1)) {
                        cs.newLineAtOffset(0, -14);
                        cs.showText(line);
                    }
                    cs.endText();
                }
            }
            document.save(file);
        }
        return file;
    }

    /** Erzeugt ein PDF mit einer leeren Seite (kein extrahierbarer Text). */
    static File createEmptyPdf(File dir) throws IOException {
        File file = new File(dir, "empty-" + System.nanoTime() + ".pdf");
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage(PDRectangle.A4));
            document.save(file);
        }
        return file;
    }

    /** Erzeugt eine Datei mit {@code .pdf}-Endung, die kein gültiges PDF ist. */
    static File createCorruptPdf(File dir) throws IOException {
        File file = new File(dir, "corrupt-" + System.nanoTime() + ".pdf");
        Files.writeString(file.toPath(), "This is definitely not a valid PDF file.");
        return file;
    }

    /** Erzeugt einen längeren Fließtext (mehrere hundert Zeichen) für Splitter-Tests. */
    static String longText(int paragraphs, int wordsPerParagraph) {
        StringBuilder sb = new StringBuilder();
        String[] words = {"Projekt", "X", "liefert", "saubere", "Chunks", "fur", "die", "Suche",
                "und", "wird", "von", "allen", "Modulen", "gemeinsam", "genutzt", "und", "getestet"};
        for (int p = 0; p < paragraphs; p++) {
            for (int w = 0; w < wordsPerParagraph; w++) {
                sb.append(words[(p * 7 + w) % words.length]).append(' ');
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
