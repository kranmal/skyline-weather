import SwiftUI

/// The official scale's own green, yellow, red and purple, darkened where white text sits on them.
extension Band {
    var label: String { rawValue }
    var colour: Color { switch self { case .low: Color(0x2B7D4B); case .moderate: .sun; case .high: Color(0xC22F1D); case .veryHigh: Color(0x6F3796) } }
    var text: Color { self == .moderate ? .ink : .white }
    var wash: Color { switch self { case .low: Color(0xBFE0C6); case .moderate: Color(0xFBE3A0); case .high: Color(0xF2B8A6); case .veryHigh: Color(0xD9C3E8) } }
}

extension String { var capitalisedFirst: String { prefix(1).uppercased() + dropFirst() } }
