package com.convertx2x.office2md.presentation;

import org.apache.poi.sl.draw.DrawTextFragment;
import org.apache.poi.sl.draw.DrawTextParagraph;
import org.apache.poi.sl.usermodel.TextParagraph;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.text.AttributedCharacterIterator;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;

/**
 * A POI paragraph whose lines are placed by a {@link LineSpacing} rule instead of the drawing font's metrics.
 *
 * <p>Each line is a box as tall as the rule's advance for its largest font size, scaled by the paragraph's
 * line spacing, with the baseline a fixed depth above the bottom of the box. Boxes stack without gaps, in a
 * paragraph and from one paragraph to the next.
 *
 * <p>POI 5.5.1 keeps its own pen arithmetic in {@code DrawTextParagraph.draw} and
 * {@code DrawTextShape.drawParagraphs}; this class only chooses the three values that arithmetic reads
 * (each line's height and leading, and the first line's leading) and corrects the paragraph height it
 * reports. Recheck the formulas below when POI is upgraded.
 *
 * <p>Each line is still drawn by the fragment the draw factory made for it, so a factory that supplies its
 * own fragments keeps seeing every line.
 */
class SpacedParagraph extends DrawTextParagraph {
    private final LineSpacing spacing;

    SpacedParagraph(TextParagraph<?, ?, ?> paragraph, LineSpacing spacing) {
        super(paragraph);
        this.spacing = spacing;
    }

    @Override
    protected void breakText(Graphics2D graphics) {
        super.breakText(graphics);
        respace();
    }

    /** Applies the rule to {@link #lines}; call it again after replacing them. */
    protected final void respace() {
        List<DrawTextFragment> spaced = new ArrayList<>(lines.size());
        SpacedLine previous = null;
        for (DrawTextFragment line : lines) {
            DrawTextFragment drawn = line instanceof SpacedLine spacedLine ? spacedLine.drawn : line;
            TextLayout layout = drawn.getLayout();
            double size = fontSize(drawn.getAttributedString());
            if (size <= 0) {
                // POI always records a size; without one, fall back to the drawn glyphs' extent.
                size = layout.getAscent() + layout.getDescent();
            }
            double advance = spacing.advance(size);
            double depth = spacing.depth(size);
            // Before a line POI moves up by (its leading + the previous line's descent) from the previous
            // line's bottom, down by the spaced height and up by the ascent to reach the line's top, where
            // "bottom" is the previous top plus its height. A paragraph's first line has no previous line
            // and starts from the paragraph's top. These leadings put every baseline one depth above the
            // bottom of its box.
            double leading = previous == null ? depth
                    : previous.advance - previous.getLayout().getAscent() - previous.getLayout().getDescent()
                            - previous.depth + depth;
            previous = new SpacedLine(drawn, advance, depth, leading);
            spaced.add(previous);
        }
        lines.clear();
        lines.addAll(spaced);
    }

    /** POI adds this above the first line of a text body, whose top it then uses as the line's top. */
    @Override
    public float getFirstLineLeading() {
        if (lines.isEmpty() || !(lines.get(0) instanceof SpacedLine first)) {
            return super.getFirstLineLeading();
        }
        Double lineSpacing = paragraph.getLineSpacing();
        double height = lineSpacing == null ? first.advance
                : lineSpacing > 0 ? lineSpacing * 0.01 * first.advance : -lineSpacing;
        return (float) (height - first.depth - first.getLayout().getAscent());
    }

    /** After drawing, POI's height ends one line height below the last line's top; end it at the box bottom. */
    @Override
    public double getY() {
        double height = super.getY();
        if (!lines.isEmpty() && lines.get(lines.size() - 1) instanceof SpacedLine last) {
            height -= last.advance - last.depth - last.getLayout().getAscent();
        }
        return height;
    }

    private static double fontSize(AttributedString text) {
        AttributedCharacterIterator runs = text.getIterator();
        double largest = 0;
        for (int index = runs.getBeginIndex(); index < runs.getEndIndex(); index = runs.getRunLimit()) {
            runs.setIndex(index);
            Object font = runs.getAttribute(TextAttribute.FONT);
            Object size = runs.getAttribute(TextAttribute.SIZE);
            if (font instanceof Font value) {
                largest = Math.max(largest, value.getSize2D());
            } else if (size instanceof Number value) {
                largest = Math.max(largest, value.doubleValue());
            }
        }
        return largest;
    }

    /** Reports the rule's height and leading for a line and leaves positioning and drawing to its fragment. */
    private static final class SpacedLine extends DrawTextFragment {
        private final DrawTextFragment drawn;
        private final double advance;
        private final double depth;
        private final double leading;

        private SpacedLine(DrawTextFragment drawn, double advance, double depth, double leading) {
            super(drawn.getLayout(), drawn.getAttributedString());
            this.drawn = drawn;
            this.advance = advance;
            this.depth = depth;
            this.leading = leading;
        }

        @Override
        public void setPosition(double x, double y) {
            drawn.setPosition(x, y);
        }

        @Override
        public void draw(Graphics2D graphics) {
            drawn.draw(graphics);
        }

        @Override
        public float getHeight() {
            return (float) advance;
        }

        @Override
        public float getLeading() {
            return (float) leading;
        }
    }
}
