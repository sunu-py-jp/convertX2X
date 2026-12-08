package com.convertx2x.office2md.presentation;

/**
 * PowerPoint's single line spacing: 1.2 x the font size, with the baseline 85% down the line.
 *
 * <p>Measured on PowerPoint for Windows with ＭＳ ゴシック and Noto Sans JP at 16pt: both advanced 19.2pt per
 * line, inside a paragraph and across paragraph breaks, and their first baselines lay 83-88% down the first
 * line. Other typefaces were not measured, and PowerPoint may give some of them a taller line.
 *
 * <p>POI instead derives the advance from the ascent and descent of the font it draws with, adds 15% when
 * that font reports no leading, and adds the previous line's descent at every paragraph break. That is about
 * 1.6 x PowerPoint's spacing with Noto Sans CJK and 1.3 x with BIZ UDPGothic, so text ran out of shapes
 * PowerPoint had sized.
 */
final class PowerPointLineSpacing implements LineSpacing {
    private static final double ADVANCE_PER_SIZE = 1.2;
    private static final double DEPTH_PER_ADVANCE = 0.15;

    @Override
    public double advance(double fontSize) {
        return ADVANCE_PER_SIZE * fontSize;
    }

    @Override
    public double depth(double fontSize) {
        return DEPTH_PER_ADVANCE * advance(fontSize);
    }
}
