package uz.shukurov.izohlilugat;

import org.junit.Test;
import org.w3c.dom.Node;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Check actual resource overrides, including text on a highlighted word or selected row. */
public final class PaletteTest {
    private final Map<String, String> colors = new HashMap<>();

    @Test public void goldAndReadableTextInBothThemes() throws Exception {
        read("values");
        assertEquals("#EDBE2E", color("chrome"));
        checkContrast();
        read("values-night");
        assertEquals("#EDBE2E", color("accent"));
        contrast("search_outline", "surface", 3);
        contrast("search_outline", "chrome", 3);
        checkContrast();
    }

    private void checkContrast() {
        contrast("on_chrome", "chrome", 4.5);
        contrast("brass", "chrome", 3);
        contrast("on_accent", "accent", 4.5);
        contrast("warning", "paper", 4.5);
        for (String background : new String[]{"paper", "surface", "accent_tint"}) {
            for (String text : new String[]{"heading", "ink", "secondary", "accent"}) {
                contrast(text, background, 4.5);
            }
            contrast("saved", background, 3);
            contrast("muted_icon", background, 3);
        }
        for (String text : new String[]{"ink", "heading", "secondary", "accent"}) {
            contrast(text, "match", 4.5);
        }
    }

    private void read(String directory) throws Exception {
        File file = new File("src/main/res/" + directory + "/colors.xml");
        Node node = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                .getDocumentElement().getFirstChild();
        for (; node != null; node = node.getNextSibling()) {
            if ("color".equals(node.getNodeName())) {
                colors.put(node.getAttributes().getNamedItem("name").getNodeValue(), node.getTextContent());
            }
        }
    }

    private String color(String name) {
        String value = colors.get(name);
        return value.startsWith("@color/") ? color(value.substring(7)) : value;
    }

    private void contrast(String foreground, String background, double minimum) {
        double a = luminance(color(foreground)), b = luminance(color(background));
        double ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
        assertTrue(foreground + " on " + background + " has contrast " + ratio, ratio >= minimum);
    }

    private static double luminance(String value) {
        int rgb = Integer.parseInt(value.substring(1), 16);
        return 0.2126 * channel(rgb >> 16) + 0.7152 * channel(rgb >> 8) + 0.0722 * channel(rgb);
    }

    private static double channel(int value) {
        double s = (value & 0xff) / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
