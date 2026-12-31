import SwiftUI

enum TodoPalette {
    static let accent = Color(red: 0.871, green: 0.298, blue: 0.290)     // #DE4C4A
    static let p1 = Color(red: 0.937, green: 0.267, blue: 0.267)         // #EF4444
    static let p2 = Color(red: 0.961, green: 0.620, blue: 0.043)         // #F59E0B
    static let p3 = Color(red: 0.231, green: 0.510, blue: 0.965)         // #3B82F6
    static let p4 = Color(red: 0.392, green: 0.455, blue: 0.545)         // #64748B
    static let okGreen = Color(red: 0.133, green: 0.773, blue: 0.369)    // #22C55E
    static let overdue = Color(red: 0.973, green: 0.443, blue: 0.443)    // #F87171
    static let labelTint = Color(red: 0.769, green: 0.710, blue: 0.992)  // #C4B5FD

    static let labelColors: [(String, String)] = [
        ("charcoal", "Gray"),
        ("red", "Red"),
        ("orange", "Orange"),
        ("yellow", "Yellow"),
        ("green", "Green"),
        ("teal", "Teal"),
        ("blue", "Blue"),
        ("grape", "Purple"),
        ("magenta", "Pink"),
    ]

    static func priorityColor(_ p: Int) -> Color {
        switch p {
        case 4: return p1
        case 3: return p2
        case 2: return p3
        default: return p4
        }
    }

    static func namedColor(_ name: String) -> Color {
        switch name {
        case "berry_red": return Color(red: 0.722, green: 0.145, blue: 0.373)
        case "red": return Color(red: 0.859, green: 0.251, blue: 0.208)
        case "orange": return Color(red: 1.0, green: 0.6, blue: 0.2)
        case "yellow": return Color(red: 0.98, green: 0.816, blue: 0.0)
        case "olive_green": return Color(red: 0.686, green: 0.722, blue: 0.231)
        case "lime_green": return Color(red: 0.494, green: 0.8, blue: 0.286)
        case "green": return Color(red: 0.161, green: 0.58, blue: 0.22)
        case "mint_green": return Color(red: 0.416, green: 0.8, blue: 0.737)
        case "teal": return Color(red: 0.082, green: 0.561, blue: 0.678)
        case "sky_blue": return Color(red: 0.078, green: 0.667, blue: 0.961)
        case "light_blue": return Color(red: 0.588, green: 0.765, blue: 0.922)
        case "blue": return Color(red: 0.251, green: 0.451, blue: 1.0)
        case "grape": return Color(red: 0.533, green: 0.302, blue: 1.0)
        case "violet": return Color(red: 0.686, green: 0.22, blue: 0.922)
        case "lavender": return Color(red: 0.922, green: 0.588, blue: 0.922)
        case "magenta": return Color(red: 0.878, green: 0.318, blue: 0.58)
        case "salmon": return Color(red: 1.0, green: 0.553, blue: 0.522)
        default: return Color(red: 0.502, green: 0.502, blue: 0.502)
        }
    }
}
