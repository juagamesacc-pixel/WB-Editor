package com.jua.wbeditor.ui.theme

import androidx.compose.ui.graphics.Color

// Dark Studio Palette
val DarkBackground = Color(0xFF0F1115)
val DarkSurface = Color(0xFF171A21)
val DarkSurfaceVariant = Color(0xFF202530)
val DarkSurfaceElevated = Color(0xFF262C3A)
val DarkPrimary = Color(0xFF5B7CFA)
val DarkOnPrimary = Color(0xFFFFFFFF)
val DarkPrimaryContainer = Color(0xFF233058)
val DarkOnPrimaryContainer = Color(0xFFDCE4FF)
val DarkSecondary = Color(0xFF38BDF8)
val DarkOnSecondary = Color(0xFF041C2B)
val DarkSecondaryContainer = Color(0xFF153447)
val DarkOnSecondaryContainer = Color(0xFFC9ECFF)
val DarkTertiary = Color(0xFFFF5C5C)
val DarkOnTertiary = Color(0xFFFFFFFF)
val DarkTertiaryContainer = Color(0xFF4F1B1E)
val DarkOnTertiaryContainer = Color(0xFFFFDAD8)
val DarkOnBackground = Color(0xFFF2F4F8)
val DarkOnSurface = Color(0xFFF2F4F8)
val DarkOnSurfaceVariant = Color(0xFFA0A8B8)
val DarkOutline = Color(0xFF2E3545)
val DarkOutlineVariant = Color(0xFF222733)

// Light Studio Palette
val LightBackground = Color(0xFFF5F7FA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFEBEEF4)
val LightSurfaceElevated = Color(0xFFF9FAFC)
val LightPrimary = Color(0xFF3B5BDB)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFDFE6FF)
val LightOnPrimaryContainer = Color(0xFF112268)
val LightSecondary = Color(0xFF0284C7)
val LightOnSecondary = Color(0xFFFFFFFF)
val LightSecondaryContainer = Color(0xFFD9F0FF)
val LightOnSecondaryContainer = Color(0xFF08334A)
val LightTertiary = Color(0xFFE03131)
val LightOnTertiary = Color(0xFFFFFFFF)
val LightTertiaryContainer = Color(0xFFFFE1E1)
val LightOnTertiaryContainer = Color(0xFF540C0C)
val LightOnBackground = Color(0xFF141820)
val LightOnSurface = Color(0xFF141820)
val LightOnSurfaceVariant = Color(0xFF5B6475)
val LightOutline = Color(0xFFD5DCE6)
val LightOutlineVariant = Color(0xFFE6EAF0)

// Syntax Highlighting Tokens
data class SyntaxColors(
    val directive: Color,
    val command: Color,
    val stringLiteral: Color,
    val numberOrUnit: Color,
    val idRef: Color,
    val comment: Color,
    val propertyKey: Color,
    val errorUnderline: Color,
    val editorBg: Color,
    val gutterBg: Color,
    val gutterText: Color,
    val activeLineBg: Color,
    val overlapHighlightBg: Color,
    val overlapCauseBg: Color,
    val overlapGutterAccent: Color
)

val DarkSyntaxColors = SyntaxColors(
    directive = Color(0xFFC084FC),
    command = Color(0xFF60A5FA),
    stringLiteral = Color(0xFF4ADE80),
    numberOrUnit = Color(0xFFFBBF24),
    idRef = Color(0xFFFB7185),
    comment = Color(0xFF64748B),
    propertyKey = Color(0xFF38BDF8),
    errorUnderline = Color(0xFFFF5C5C),
    editorBg = Color(0xFF12151B),
    gutterBg = Color(0xFF0D0F14),
    gutterText = Color(0xFF566074),
    activeLineBg = Color(0xFF1C212B),
    overlapHighlightBg = Color(0x38FACC15),
    overlapCauseBg = Color(0x99F59E0B),
    overlapGutterAccent = Color(0xFFFACC15)
)

val LightSyntaxColors = SyntaxColors(
    directive = Color(0xFF7C3AED),
    command = Color(0xFF2563EB),
    stringLiteral = Color(0xFF15803D),
    numberOrUnit = Color(0xFFB45309),
    idRef = Color(0xFFE11D48),
    comment = Color(0xFF94A3B8),
    propertyKey = Color(0xFF0369A1),
    errorUnderline = Color(0xFFDC2626),
    editorBg = Color(0xFFFAFBFD),
    gutterBg = Color(0xFFF1F4F8),
    gutterText = Color(0xFF8B95A5),
    activeLineBg = Color(0xFFEDF2FA),
    overlapHighlightBg = Color(0x4DFEF08A),
    overlapCauseBg = Color(0xB8F59E0B),
    overlapGutterAccent = Color(0xFFCA8A04)
)
