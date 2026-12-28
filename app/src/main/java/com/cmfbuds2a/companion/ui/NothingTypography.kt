package com.cmfbuds2a.companion.ui

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.cmfbuds2a.companion.R

/**
 * Offline bundled Nothing-inspired dot-matrix typography.
 * Uses Google Fonts OFL `Doto[ROND,wght].ttf` (roundness `ROND=100`, weight `700`) for
 * crisp circular LED dot-matrix lettering matching classic Nothing NDot hardware wordmarks.
 */
@OptIn(ExperimentalTextApi::class)
val NothingDotMatrixFontFamily: FontFamily = FontFamily(
    Font(
        resId = R.font.doto_nothing,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(500),
            FontVariation.Setting("ROND", 100f),
        ),
    ),
    Font(
        resId = R.font.doto_nothing,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(650),
            FontVariation.Setting("ROND", 100f),
        ),
    ),
    Font(
        resId = R.font.doto_nothing,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(800),
            FontVariation.Setting("ROND", 100f),
        ),
    ),
)

val NothingPixelAccentFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.silkscreen_bold, weight = FontWeight.Bold),
)

val NothingWordmarkStyle: TextStyle = TextStyle(
    fontFamily = NothingDotMatrixFontFamily,
    fontWeight = FontWeight.Bold,
    letterSpacing = 0.06.em,
    lineHeight = 22.sp,
)
