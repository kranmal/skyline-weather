import Foundation

/// How rude Keith is. The raw values are saved on the phone, so renaming one would lose the setting.
enum Mood: String, Codable, CaseIterable {
    case polite = "POLITE", dry = "DRY", rude = "RUDE", silent = "SILENT"

    var label: String { rawValue.capitalized }
    var detail: String {
        switch self {
        case .polite: "For when your mum's round"
        case .dry: "A raised eyebrow"
        case .rude: "The usual Keith"
        case .silent: "Just the forecast"
        }
    }
    var sample: String? {
        switch self {
        case .polite: "Rain from four. A coat would be wise."
        case .dry: "Rain from four. What a surprise."
        case .rude: "Rain at four. You'll forget your coat, you soggy biscuit."
        case .silent: nil
        }
    }
}

/// Earthquakes from this size, and air pollution from "high", are never joked about. Nor are weather warnings.
let seriousMag = 4.0
let seriousAir = 7

struct Lines {
    fileprivate let polite: String, dry: String, rude: [String]

    func say(_ mood: Mood, _ turn: Int) -> String? {
        switch mood {
        case .polite: polite
        case .dry: dry
        case .rude: rude[floorMod(turn, rude.count)]
        case .silent: nil
        }
    }
}

private func lines(_ polite: String, _ dry: String, _ rude: String...) -> Lines { Lines(polite: polite, dry: dry, rude: rude) }

func todayLines(_ f: Forecast) -> Lines {
    let soon = f.rain.first { $0.mm >= 0.1 }?.start
    let later = f.hours.prefix(12).first { $0.rainMm >= 0.2 }?.time
    let at = (soon ?? later)?.clock
    if f.code >= 95 { return lines("Thunder about. Best to stay in.", "Free light show. Watch it through glass.", "Thunder. I'm staying in. You go first.") }
    if isSnow(f.code) { return lines("It's snowing. Wrap up warm.", "Snow. The trains will be thrilled.", "Snow. I blend in. You look like a lost sock.") }
    if let soon, soon <= f.now {
        return lines(
            "It's raining. Take an umbrella.", "Raining. Try to act surprised.",
            "It's raining, genius. Look up. No, don't.", "Wet, isn't it? I'm waterproof. Shame about you."
        )
    }
    if let at {
        return lines(
            "Rain around \(at). A coat would be wise.", "Rain around \(at). What a surprise.",
            "Rain around \(at). You'll forget your coat and blame me.", "Rain around \(at). I'll be laughing from a dry chimney."
        )
    }
    if f.code == 45 || f.code == 48 { return lines("It's foggy. Take care out there.", "Fog. Lovely views of fog.", "Fog. Best you've ever looked.") }
    if f.temp >= 25 { return lines("It's warm. Drink plenty of water.", "Hot. Britain will now stop working.", "Hot. Buy an ice cream. Hold it up high, near me.") }
    if f.temp <= 0 { return lines("It's freezing. Watch for ice.", "Below zero. Bracing, apparently.", "Freezing. I'm wearing nothing and I'm fine.") }
    if f.gust >= 35 { return lines("It's gusty. Hold on to your hat.", "Windy. Your hair had a good run.", "Hold on to your hat. Or don't. I collect hats.") }
    if !f.hours[0].isDay { return lines("A quiet night. Sleep well.", "It's dark. That's normal.", "Go to bed. The bins are mine now.") }
    if f.code <= 1 { return lines("It's a lovely day. Enjoy it.", "Sun. Don't get attached.", "Sunny. Eat your chips outside. Look away for a bit.") }
    return lines("Dry for now. Have a good day.", "Grey. How novel.", "Nothing happening. A bit like you.", "It's chip weather. It's always chip weather.")
}

/// A yellow warning leaves Keith outside, but not joking about the weather it covers.
let yellowLines = lines("There's a yellow warning out. Please read it.", "There's a yellow warning. Worth a read.", "There's a yellow warning. Read that, not me.")

func dayLines(_ d: Day) -> Lines {
    if d.code >= 95 { return lines("Thunder is possible. Plan indoors.", "Thunder. Cancel the kite.", "Thunder. Leave the umbrella, you lightning rod.") }
    if isSnow(d.code) { return lines("Snow is possible. Wrap up warm.", "Snow, or slush with ambition.", "Snow. You won't find me. Good.") }
    if d.rainMm >= 10 { return lines("A very wet day. Take a good coat.", "Quite damp. Arks are extra.", "Arks are extra.") }
    if d.rainMm >= 1 || (51...82).contains(d.code) { return lines("Some rain. Pack an umbrella.", "Some rain. Half a coat, then.", "Wet. Half a coat should do you.") }
    if d.high >= 25 { return lines("A hot day. Drink plenty of water.", "Hot. Complain by noon.", "Hot. You'll go the colour of my legs.") }
    if d.low <= 0 { return lines("A cold night. Watch for ice.", "Cold. Find the scraper.", "Frosty. Your windscreen looks better than you do.") }
    if d.code <= 1 { return lines("A sunny day. Enjoy it.", "Sun. I'll alert the papers.", "Sun. In Britain. I've alerted the papers.") }
    return lines("A dry day.", "Dry. Try to contain yourself.", "Dry and dull. You'll fit right in.")
}

let radarLines = lines("Here's where the rain has been.", "I flew through it. Two stars.", "I flew through it. Two stars.", "That's rain. You're the dot. Work it out.")

func airLines(_ index: Int) -> Lines {
    if index <= 3 { return lines("The air is good. Enjoy it.", "Breathe in. It's free.", "Fresh. Apart from me.") }
    return lines("The air could be better today.", "The air has texture today.", "I've smelled better bins.")
}

func quakeLines(_ mag: Double) -> Lines {
    if mag < 3 { return lines("A small one. Nothing to worry about.", "I've had stronger sneezes.", "I felt nothing. Story of my life.") }
    return lines("A little shake.", "Tea may have rippled.", "Somebody drop something? Was it you?")
}

let noQuakeLines = lines("All quiet.", "The ground is staying put.", "Nothing. The ground's as lazy as you.")
