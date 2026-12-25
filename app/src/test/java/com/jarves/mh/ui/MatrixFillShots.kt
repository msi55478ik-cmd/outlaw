package com.jarves.mh.ui

import org.robolectric.annotation.Config

// I1 (0.3.0-rc1): fills the holes of the screenshot matrix so every shot class renders in
// fr/en x light/dark, fr 150 % in both themes and Arabic RTL in both themes. Review-only shots (no goldens).

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class MarkdownCodeShotsFrDarkLargeFontFill : MarkdownCodeShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatL03ShotsFrDarkLargeFontFill : ChatL03Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatL03ShotsEnDarkFill : ChatL03Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatL03ShotsArDarkFill : ChatL03Shots("ar_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatL03ShotsArLightFill : ChatL03Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatL2ShotsFrDarkLargeFontFill : ChatL2Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatL2ShotsArLightFill : ChatL2Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatL3ShotsFrDarkLargeFontFill : ChatL3Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatL3ShotsEnDarkFill : ChatL3Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatL3ShotsFrLightLargeFontFill : ChatL3Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatL3ShotsArLightFill : ChatL3Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatL4ShotsFrDarkLargeFontFill : ChatL4Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatL4ShotsArLightFill : ChatL4Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ScreenShotsArLightFill : ScreenShots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class OpenCodeShotsArLightFill : OpenCodeShots("ar_light", false)

// I2 (0.3.0-rc2): FL1's shot class.
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatFL1ShotsFrDarkLargeFontFill : ChatFL1Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatFL1ShotsArLightFill : ChatFL1Shots("ar_light", false)
