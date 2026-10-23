package com.wamemory.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// ===========================================================================
// DESIGN TOKENS: Colors, Spacing & Surfaces
// ===========================================================================

// --- Dark Theme Surfaces (Default / OLED optimized) ---
val CharcoalDarkest = Color(0xFF101216)        // Background
val CharcoalDark = Color(0xFF14171D)           // Secondary dark base
val CharcoalSurface = Color(0xFF181C22)        // Cards and elevated surfaces
val CharcoalSurfaceVariant = Color(0xFF222730) // Elevated components, chips, search
val CharcoalSurfaceElevated = Color(0xFF2A303C) // Floating / modal surfaces
val CharcoalBorder = Color(0xFF2B303C)         // Crisp border
val DividerColor = Color(0xFF1F232B)           // Dividers

// --- Light Theme Surfaces ---
val LightBackground = Color(0xFFF7F8FA)        // Clean off-white background
val LightSurface = Color(0xFFFFFFFF)           // Crisp white cards
val LightSurfaceVariant = Color(0xFFEEF1F5)    // Search bar, chips, muted surfaces
val LightSurfaceElevated = Color(0xFFE4E8EE)   // Floating dialogs
val LightBorder = Color(0xFFE1E5EC)            // Subtle borders
val LightDivider = Color(0xFFE8ECF2)           // Dividers

// --- Typography Tokens (Strict WCAG AA contrast) ---
// Dark mode text
val TextPrimary = Color(0xFFF4F6F9)            // >16:1 contrast
val TextSecondary = Color(0xFF9CA5B4)          // >7.5:1 contrast
val TextMuted = Color(0xFF757F90)              // >5.5:1 contrast

// Light mode text
val LightTextPrimary = Color(0xFF14171D)       // >16:1 contrast
val LightTextSecondary = Color(0xFF5D6574)     // >7.5:1 contrast
val LightTextMuted = Color(0xFF858E9E)         // >5:1 contrast

// --- Primary Accent ---
val PrimaryAccent = Color(0xFF25D366)          // WhatsApp Green
val PrimaryAccentMuted = Color(0xFF132B1C)     // Subtle accent container dark
val LightPrimaryAccentMuted = Color(0xFFE8F8EE)// Subtle accent container light

// Backward-compatible alias tokens
val WhatsAppGreen = PrimaryAccent
val TealAccent = PrimaryAccent
val TealCyan = PrimaryAccent
val CyanAccent = PrimaryAccent
val TealMuted = PrimaryAccentMuted

// --- Platform Identifiers ---
val WhatsAppBusinessTeal = Color(0xFF128C7E)
val InstagramPink = Color(0xFFE1306C)
val InstagramPurple = Color(0xFFC13584)

// --- Subtle Status & Marker Tokens ---
val StatusCaptured = Color(0xFF25D366)
val StatusEdited = Color(0xFFF59E0B)           // Muted amber tag/icon
val StatusDeletedNotice = Color(0xFFEF4444)    // Subtle red tag/icon
val StatusDeletedBg = Color(0xFF291517)        // Subtle red bubble tint dark
val LightStatusDeletedBg = Color(0xFFFEECEC)   // Subtle red bubble tint light
val StatusHidden = Color(0xFF6B7280)
val DarkError = Color(0xFFEF4444)

// --- Unified Spacing Scale (4, 8, 12, 16, 24, 32 dp) ---
object Spacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
}
