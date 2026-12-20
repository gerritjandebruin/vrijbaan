import SwiftUI
import UIKit

/// Een kleur voor licht en donker, zoals in de Android-app (Theme.kt).
private func adaptive(_ light: UInt32, _ dark: UInt32) -> Color {
    Color(UIColor { traits in
        let hex = traits.userInterfaceStyle == .dark ? dark : light
        return UIColor(
            red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    })
}

private func fixed(_ hex: UInt32) -> Color {
    Color(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
}

/**
 * Kleuren met een betekenis in het verkeer. Bewust los van het systeemaccent: rood betekent hier altijd
 * file of dicht.
 */
enum Traffic {
    static let jam = adaptive(0xE5322B, 0xFF5A52)
    static let slow = adaptive(0xF29D00, 0xFFB020)
    static let free = adaptive(0x1FA463, 0x3DD68C)
    static let noData = adaptive(0xD5D9E0, 0x3A414D)
    static let board = adaptive(0x15181D, 0x0A0C0F)
    static let boardEdge = adaptive(0x15181D, 0x2E343E)
    static let rail = adaptive(0xDDE1E7, 0x2A303A)
}

enum Palette {
    static let accent = adaptive(0x9A6B00, 0xFFC233)
    static let accentContainer = adaptive(0xFFE7A8, 0x3A2F10)
    static let background = adaptive(0xF3F4F7, 0x0E1116)
    static let card = adaptive(0xFFFFFF, 0x161A21)
    static let cardHigh = adaptive(0xFFFFFF, 0x1C2129)
    static let secondaryCard = adaptive(0xE4E8EE, 0x2A303A)
    static let track = adaptive(0xE6E9EE, 0x1A1F27)
    static let text = adaptive(0x14171C, 0xE9ECF1)
    static let muted = adaptive(0x5B6472, 0x9AA4B2)
    static let errorContainer = adaptive(0xFFE3E0, 0x3B1715)
    static let onErrorContainer = adaptive(0x410002, 0xFFDAD6)

    static let signRed = fixed(0xD5202A)
    static let boardRed = fixed(0xFF3B30)
    static let boardGreen = fixed(0x34C759)
    static let boardAmber = fixed(0xFFB020)
    static let boardGrey = fixed(0xBFC5CD)
    static let shieldYellow = fixed(0xFFCC00)
    static let ink = fixed(0x111111)
}

/// Kleur bij een gemeten snelheid: rood file, oranje langzaam, groen door.
func speedColor(_ kmh: Double?) -> Color {
    color(for: speedBand(kmh))
}

func color(for band: SpeedBand) -> Color {
    switch band {
    case .jam: Traffic.jam
    case .slow: Traffic.slow
    case .free: Traffic.free
    case .noData: Traffic.noData
    }
}

extension Font {
    /// Grote cijfers (afstand, snelheid) met vaste breedte, zodat ze niet verspringen.
    static func number(_ size: CGFloat) -> Font {
        .system(size: size, weight: .black).monospacedDigit()
    }

    /// Tijdens het rijden lees je in een blik, op armlengte in een houder: geen tekst onder de 17 punt.
    static func driving(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        .system(size: size, weight: weight)
    }
}

/// Getallen in de tijdlijn: afstand en snelheid, het eerste waar je oog op valt.
let timelineNumberSize: CGFloat = 28
