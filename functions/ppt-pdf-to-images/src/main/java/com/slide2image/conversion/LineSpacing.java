package com.slide2image.conversion;

/**
 * The vertical room a text line of a given font size takes, decided apart from the font that draws it.
 * Line placement ({@link SpacedParagraph}) and font repair ({@link PptFontDrawFactory}) meet only here,
 * so either can change without the other.
 */
interface LineSpacing {
    /** Points from the top of a line to the top of the next one at 100% line spacing. */
    double advance(double fontSize);

    /** Points from the baseline down to the bottom of that advance. */
    double depth(double fontSize);
}
