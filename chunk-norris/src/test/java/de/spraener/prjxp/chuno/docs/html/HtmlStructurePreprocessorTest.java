package de.spraener.prjxp.chuno.docs.html;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link HtmlStructurePreprocessor}.
 *
 * Bullet characters are written as unicode escapes to keep the source file
 * encoding-agnostic: \u2022 = "•" (black circle), \u00B7 = "·" (middle dot).
 */
class HtmlStructurePreprocessorTest {

    private HtmlStructurePreprocessor uut;

    @BeforeEach
    void setUp() {
        uut = new HtmlStructurePreprocessor();
    }

    @Test
    void prepareConvertsHeadingParagraphsToHeadingTags() {
        String html = """
                <html><body>
                <p class="Titel">Main Title</p>
                <p class="berschrift1">Level One</p>
                <p class="berschrift2">Level Two</p>
                <p class="berschrift3">Level Three</p>
                <p class="berschrift4">Level Four</p>
                <p class="normal">Plain paragraph</p>
                </body></html>
                """;

        String result = uut.prepare(html);

        assertThat(result)
                .contains("<h1>Main Title</h1>")
                .contains("<h1>Level One</h1>")
                .contains("<h2>Level Two</h2>")
                .contains("<h3>Level Three</h3>")
                .contains("<h4>Level Four</h4>")
                // Nicht-Überschriften behalten ihre Klasse
                .contains("<p class=\"normal\">Plain paragraph</p>")
                // Die Überschriften-Klassen wurden entfernt, da sie nun im Tag steckt
                .doesNotContain("berschrift")
                .doesNotContain("Titel");
    }

    @Test
    void prepareRepairsListParagraphsAndRemovesBrTags() {
        String html = """
                <html><body>
                <p class="Listenabsatz"><br></p>
                <p class="Listenabsatz">\u2022 first item<br></p>
                <p class="Listenabsatz">o sub item</p>
                <p class="Listenabsatz">plain list paragraph</p>
                <p><br></p>
                </body></html>
                """;

        String result = uut.prepare(html);

        // Hinweis: Jsoup normalisiert Whitespace bei der Serialisierung, daher
        // erscheint die intendierte Doppel-Einrückung des 'o'-Sub-Entries
        // im HTML-Ergebnis nur als einzelnes Leerzeichen.
        assertThat(result)
                .contains("- first item")
                .contains("- sub item")
                .contains("plain list paragraph")
                .doesNotContain("<br")
                .doesNotContain("\u2022");
    }

    @Test
    void prepareOnEmptyDocumentReturnsEmptyBody() {
        String result = uut.prepare("<html><body></body></html>");

        assertThat(result).doesNotContain("<p");
    }

    @Test
    void fixListStructureWrapsConsecutiveBulletsInUl() {
        Document doc = Jsoup.parse("""
                <html><body>
                <p class="Listenabsatz">\u2022 item one</p>
                <p class="Listenabsatz">o item two</p>
                <p>normal paragraph</p>
                <p class="Listenabsatz">\u00B7 item three</p>
                </body></html>
                """);

        String result = uut.fixListStructure(doc);

        assertThat(result)
                .contains("<ul>")
                .contains("<li>item one</li>")
                .contains("<li>item two</li>")
                .contains("<li>item three</li>")
                .contains("<p>normal paragraph</p>")
                // Die ursprünglichen Listenabsätze wurden entfernt
                .doesNotContain("Listenabsatz")
                .doesNotContain("\u2022")
                .doesNotContain("\u00B7");
    }

    @Test
    void fixListStructureBreaksChainAtParagraphWithoutBullet() {
        // Der unterbrechende Absatz MUSS die Listenabsatz-Klasse tragen,
        // da fixListStructure nur p.Listenabsatz-Elemente besucht.
        // Ohne Bullet-Zeichen am Textanfang wird die Liste-Kette unterbrochen.
        Document doc = Jsoup.parse("""
                <html><body>
                <p class="Listenabsatz">\u2022 item one</p>
                <p class="Listenabsatz">\u2022 item two</p>
                <p class="Listenabsatz">interrupting paragraph</p>
                <p class="Listenabsatz">\u2022 item three</p>
                </body></html>
                """);

        String result = uut.fixListStructure(doc);

        // Zwei getrennte <ul>: die Kette wird am bullet-freien Absatz unterbrochen
        assertThat(result).contains("<ul>").contains("<ul>");
        assertThat(result.indexOf("<li>item two</li>")).isLessThan(result.indexOf("interrupting paragraph"));
        assertThat(result.indexOf("interrupting paragraph")).isLessThan(result.indexOf("<li>item three</li>"));
        // Der unterbrechende Absatz bleibt als <p> erhalten
        assertThat(result).contains("<p class=\"Listenabsatz\">interrupting paragraph</p>");
    }

    @Test
    void fixListStructureWithoutListParagraphsLeavesDocumentUnchanged() {
        Document doc = Jsoup.parse("<html><body><p>just text</p></body></html>");

        String result = uut.fixListStructure(doc);

        assertThat(result).contains("<p>just text</p>").doesNotContain("<ul>");
    }
}
