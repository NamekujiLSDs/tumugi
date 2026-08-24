package cc.namekuji.tumugi.ui.theme

import androidx.compose.ui.graphics.Color

// Modern Neutral Theme Colors
val ModernDarkBg = Color(0xFF121214)
val ModernDarkSurface = Color(0xFF1C1C1E)
val ModernDarkCard = Color(0xFF262629)
val ModernDarkLine = Color(0xFF38383C)
val ModernTextPrimary = Color(0xFFF2F2F7)
val ModernTextSecondary = Color(0xFF8E8E93)
// Danger / Error Colors (Refined for Dark and Light to prevent glaring red in Dark Mode)
val ModernDangerLight = Color(0xFFDC2626)          // Vivid red for light backgrounds
val ModernDangerDark = Color(0xFFF87171)           // Soft coral/rose for dark mode accents
val ModernDangerContainerDark = Color(0xFF3F1D20)  // Deep muted crimson container for dark mode
val ModernDangerOnContainerDark = Color(0xFFFCA5A5) // Soft light rose for dark mode button text
val ModernDanger = ModernDangerDark

// Default Modern Accent (Clean Blue)
val ModernBlue = Color(0xFF3B82F6)
val ModernBlueWeak = Color(0x263B82F6)

// Compatibility Tokens
val TumugiAmber = Color(0xFF3B82F6)
val TumugiAmberWeak = Color(0x263B82F6)
val TumugiIndigo = Color(0xFF6366F1)
val TumugiIndigoWeak = Color(0x246366F1)
val TumugiBgDark = ModernDarkBg
val TumugiSurfaceDark = ModernDarkSurface
val TumugiCardDark = ModernDarkCard
val TumugiLineDark = ModernDarkLine
val TumugiTextLight = ModernTextPrimary
val TumugiMuted = ModernTextSecondary
val TumugiDanger = ModernDangerDark

// Modern Calm Book Cover Gradients (Sophisticated Muted Tones)
val CoverGrad1Start = Color(0xFF23272F)
val CoverGrad1End = Color(0xFF16181D)
val CoverGrad2Start = Color(0xFF1E2522)
val CoverGrad2End = Color(0xFF131815)
val CoverGrad3Start = Color(0xFF252220)
val CoverGrad3End = Color(0xFF181615)
val CoverGrad4Start = Color(0xFF20242E)
val CoverGrad4End = Color(0xFF151820)
val CoverGrad5Start = Color(0xFF262224)
val CoverGrad5End = Color(0xFF191618)
val CoverGrad6Start = Color(0xFF222620)
val CoverGrad6End = Color(0xFF151814)
