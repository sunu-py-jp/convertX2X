package com.convertx2x.office2md.presentation;

import com.convertx2x.office2md.conversion.ConversionLimits;
import org.apache.poi.common.usermodel.fonts.FontGroup;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.sl.usermodel.Insets2D;
import org.apache.poi.sl.usermodel.SlideShow;
import org.apache.poi.sl.usermodel.TextRun;
import org.apache.poi.sl.usermodel.TextShape;
import org.apache.poi.sl.usermodel.VerticalAlignment;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Text lines in a slide preview must sit where PowerPoint puts them, not where the replacement font's own
 * metrics would. PowerPoint for Windows advanced 16pt lines of both ＭＳ ゴシック and Noto Sans JP by 19.2pt (1.2 x the size),
 * inside a paragraph and across paragraph breaks alike; the baseline lies 85% down each line.
 * Every fixture draws a capital H, whose lowest ink row is the baseline.
 */
class PowerPointLineSpacingTest {
    /** Not installed anywhere, so the bundled Noto Sans is drawn and the result does not depend on the host. */
    private static final String MISSING_FONT = "ConvertX2X Missing Gothic";
    private static final int PAGE_WIDTH = 300;
    private static final int PAGE_HEIGHT = 200;
    /** Previews hold 96/72 pixels per point; drawing the shape three times as large gives four per point. */
    private static final double ENLARGEMENT = 3;
    private static final double PIXELS_PER_POINT = 96.0 / 72.0 * ENLARGEMENT;
    /** The transparent margin the renderer leaves around the requested bounds, in points. */
    private static final double PADDING = 6;
    private static final double BOX_TOP = 20;
    private static final double TOLERANCE = 0.5;

    @ParameterizedTest
    @ValueSource(strings = {"pptx", "ppt"})
    void singleSpacedParagraphsAdvanceByTwelveTenthsOfTheFontSize(String format) throws Exception {
        double[] baselines = baselines(format, VerticalAlignment.TOP, 160,
                box -> paragraphs(box, null, 16, 16, 16, 16, 16));

        assertArrayEquals(new double[]{36.32, 55.52, 74.72, 93.92, 113.12}, baselines, TOLERANCE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pptx", "ppt"})
    void linesInsideOneParagraphAdvanceLikeSeparateParagraphs(String format) throws Exception {
        double[] baselines = baselines(format, VerticalAlignment.TOP, 160, box -> {
            box.setText("H\u000bH\u000bH");
            style(box, null, 16);
        });

        assertArrayEquals(new double[]{36.32, 55.52, 74.72}, baselines, TOLERANCE);
    }

    @Test
    void percentageLineSpacingScalesEveryLineIncludingTheFirst() throws Exception {
        double[] baselines = baselines("pptx", VerticalAlignment.TOP, 160,
                box -> paragraphs(box, 150.0, 16, 16, 16));

        // Each line is 28.8pt tall and the extra space lies above its text.
        assertArrayEquals(new double[]{45.92, 74.72, 103.52}, baselines, TOLERANCE);
    }

    @Test
    void exactLineSpacingIsTheAdvanceInPoints() throws Exception {
        double[] baselines = baselines("pptx", VerticalAlignment.TOP, 160,
                box -> paragraphs(box, -30.0, 16, 16, 16));

        assertArrayEquals(new double[]{47.12, 77.12, 107.12}, baselines, TOLERANCE);
    }

    @Test
    void emptyParagraphAdvancesLikeATextLineOfItsFontSize() throws Exception {
        double[] baselines = baselines("pptx", VerticalAlignment.TOP, 160, box -> {
            paragraphs(box, null, 16, 16, 16);
            XSLFTextParagraph blank = (XSLFTextParagraph) box.getTextParagraphs().get(1);
            blank.getTextRuns().get(0).setText("");
            // PowerPoint records the size of an empty paragraph on its end-of-paragraph properties.
            var xml = blank.getXmlObject();
            (xml.isSetEndParaRPr() ? xml.getEndParaRPr() : xml.addNewEndParaRPr()).setSz(1600);
        });

        assertArrayEquals(new double[]{36.32, 74.72}, baselines, TOLERANCE);
    }

    @Test
    void tallestRunSetsTheHeightOfItsLine() throws Exception {
        double[] baselines = baselines("pptx", VerticalAlignment.TOP, 160, box -> {
            style(box.setText("H"), 16);
            style(box.appendText("H", true), 16);
            style(box.appendText("H", false), 32);
            style(box.appendText("H", true), 16);
            spacing(box, null);
        });

        // The lines occupy 19.2pt, 38.4pt (set by the 32pt run) and 19.2pt.
        assertArrayEquals(new double[]{36.32, 71.84, 93.92}, baselines, TOLERANCE);
    }

    @Test
    void middleAnchoredTextIsCenteredOnItsLineBoxes() throws Exception {
        double[] baselines = baselines("pptx", VerticalAlignment.MIDDLE, 100,
                box -> paragraphs(box, null, 16, 16));

        // Two 19.2pt lines in a 100pt box leave 30.8pt above and below.
        assertArrayEquals(new double[]{67.12, 86.32}, baselines, TOLERANCE);
    }

    @Test
    void bottomAnchoredTextEndsAtTheBottomOfItsLastLineBox() throws Exception {
        double[] baselines = baselines("pptx", VerticalAlignment.BOTTOM, 100,
                box -> paragraphs(box, null, 16, 16));

        assertArrayEquals(new double[]{97.92, 117.12}, baselines, TOLERANCE);
    }

    /** One "H" paragraph per size, with the given line spacing (null keeps single spacing). */
    private static void paragraphs(TextShape<?, ?> box, Double lineSpacing, double... sizes) {
        box.setText(String.join("\n", Collections.nCopies(sizes.length, "H")));
        int index = 0;
        for (var paragraph : box.getTextParagraphs()) {
            for (var run : paragraph.getTextRuns()) {
                style(run, sizes[index]);
            }
            index++;
        }
        spacing(box, lineSpacing);
    }

    private static void style(TextShape<?, ?> box, Double lineSpacing, double size) {
        for (var paragraph : box.getTextParagraphs()) {
            for (var run : paragraph.getTextRuns()) {
                style(run, size);
            }
        }
        spacing(box, lineSpacing);
    }

    private static void spacing(TextShape<?, ?> box, Double lineSpacing) {
        for (var paragraph : box.getTextParagraphs()) {
            paragraph.setSpaceBefore(0.0);
            paragraph.setSpaceAfter(0.0);
            if (lineSpacing != null) {
                paragraph.setLineSpacing(lineSpacing);
            }
        }
    }

    private static void style(TextRun run, double size) {
        run.setFontFamily(MISSING_FONT);
        run.setFontFamily(MISSING_FONT, FontGroup.LATIN);
        run.setFontFamily(MISSING_FONT, FontGroup.EAST_ASIAN);
        run.setFontFamily(MISSING_FONT, FontGroup.COMPLEX_SCRIPT);
        run.setFontSize(size);
        run.setFontColor(Color.BLACK);
    }

    /** Baselines, in points from the top of the slide, of the text in one inset-free box placed at y=20. */
    private static double[] baselines(String format, VerticalAlignment anchor, double boxHeight,
                                      Consumer<TextShape<?, ?>> content) throws Exception {
        try (SlideShow<?, ?> slides = "pptx".equals(format) ? new XMLSlideShow() : new HSLFSlideShow()) {
            slides.setPageSize(new Dimension(PAGE_WIDTH, PAGE_HEIGHT));
            var slide = slides.createSlide();
            slide.setFollowMasterObjects(false);
            var box = slide.createTextBox();
            box.setAnchor(new Rectangle2D.Double(20, BOX_TOP, 240, boxHeight));
            box.setInsets(new Insets2D(0, 0, 0, 0));
            box.setVerticalAlignment(anchor);
            box.setWordWrap(true);
            content.accept(box);
            byte[] png = PresentationRenderer.png(box,
                    new Rectangle2D.Double(0, 0, PAGE_WIDTH * ENLARGEMENT, PAGE_HEIGHT * ENLARGEMENT),
                    AffineTransform.getScaleInstance(ENLARGEMENT, ENLARGEMENT), ConversionLimits.defaults());
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            try {
                List<Double> bottoms = new ArrayList<>();
                boolean inText = false;
                for (int y = 0; y < image.getHeight(); y++) {
                    boolean ink = false;
                    for (int x = 0; x < image.getWidth() && !ink; x++) {
                        int pixel = image.getRGB(x, y);
                        // The preview is transparent wherever nothing was drawn.
                        ink = (pixel >>> 24) > 127 && (pixel & 0xff) < 128;
                    }
                    if (inText && !ink) {
                        bottoms.add(y / PIXELS_PER_POINT - PADDING / ENLARGEMENT);
                    }
                    inText = ink;
                }
                return bottoms.stream().mapToDouble(Double::doubleValue).toArray();
            } finally {
                image.flush();
            }
        }
    }
}
