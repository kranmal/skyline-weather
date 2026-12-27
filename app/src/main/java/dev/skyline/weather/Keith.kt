package dev.skyline.weather

import kotlinx.serialization.Serializable

/** How rude Keith is. The names are saved on the phone, so renaming one would lose the setting. */
@Serializable
enum class Mood(val label: String, val detail: String, val sample: String?) {
    POLITE("Polite", "For when your mum's round", "Rain from four. A coat would be wise."),
    DRY("Dry", "A raised eyebrow", "Rain from four. What a surprise."),
    RUDE("Rude", "The usual Keith", "Rain at four. You'll forget your coat, you soggy biscuit."),
    SILENT("Silent", "Just the forecast", null),
}

/** Earthquakes from this size, and air pollution from "high", are never joked about. Nor are weather warnings. */
const val SERIOUS_MAG = 4.0
const val SERIOUS_AIR = 7

class Lines(private val polite: List<String>, private val dry: List<String>, private val rude: List<String>) {
    fun say(mood: Mood, turn: Int): String? {
        val all = when (mood) { Mood.POLITE -> polite; Mood.DRY -> dry; Mood.RUDE -> rude; Mood.SILENT -> return null }
        return all[Math.floorMod(turn, all.size)]
    }
}

private fun lines(polite: String, dry: String, vararg rude: String) = Lines(listOf(polite), listOf(dry), rude.toList())

fun todayLines(f: Forecast): Lines {
    val soon = f.rain.firstOrNull { it.mm >= 0.1 }?.start
    val later = f.hours.take(12).firstOrNull { it.rainMm >= 0.2 }?.time
    val at = (soon ?: later)?.format(clock)
    return when {
        f.code >= 95 -> lines("Thunder about. Best to stay in.", "Free light show. Watch it through glass.", "Thunder. I'm staying in. You go first.")
        isSnow(f.code) -> lines("It's snowing. Wrap up warm.", "Snow. The trains will be thrilled.", "Snow. I blend in. You look like a lost sock.")
        soon != null && soon <= f.now -> lines(
            "It's raining. Take an umbrella.", "Raining. Try to act surprised.",
            "It's raining, genius. Look up. No, don't.", "Wet, isn't it? I'm waterproof. Shame about you.",
        )
        at != null -> lines(
            "Rain around $at. A coat would be wise.", "Rain around $at. What a surprise.",
            "Rain around $at. You'll forget your coat and blame me.", "Rain around $at. I'll be laughing from a dry chimney.",
        )
        f.code == 45 || f.code == 48 -> lines("It's foggy. Take care out there.", "Fog. Lovely views of fog.", "Fog. Best you've ever looked.")
        f.temp >= 25 -> lines("It's warm. Drink plenty of water.", "Hot. Britain will now stop working.", "Hot. Buy an ice cream. Hold it up high, near me.")
        f.temp <= 0 -> lines("It's freezing. Watch for ice.", "Below zero. Bracing, apparently.", "Freezing. I'm wearing nothing and I'm fine.")
        f.gust >= 35 -> lines("It's gusty. Hold on to your hat.", "Windy. Your hair had a good run.", "Hold on to your hat. Or don't. I collect hats.")
        !f.hours.first().isDay -> lines("A quiet night. Sleep well.", "It's dark. That's normal.", "Go to bed. The bins are mine now.")
        f.code <= 1 -> lines("It's a lovely day. Enjoy it.", "Sun. Don't get attached.", "Sunny. Eat your chips outside. Look away for a bit.")
        else -> lines("Dry for now. Have a good day.", "Grey. How novel.", "Nothing happening. A bit like you.", "It's chip weather. It's always chip weather.")
    }
}

/** A yellow warning leaves Keith outside, but not joking about the weather it covers. */
val yellowLines = lines("There's a yellow warning out. Please read it.", "There's a yellow warning. Worth a read.", "There's a yellow warning. Read that, not me.")

fun dayLines(d: Day): Lines = when {
    d.code >= 95 -> lines("Thunder is possible. Plan indoors.", "Thunder. Cancel the kite.", "Thunder. Leave the umbrella, you lightning rod.")
    isSnow(d.code) -> lines("Snow is possible. Wrap up warm.", "Snow, or slush with ambition.", "Snow. You won't find me. Good.")
    d.rainMm >= 10 -> lines("A very wet day. Take a good coat.", "Quite damp. Arks are extra.", "Arks are extra.")
    d.rainMm >= 1 || d.code in 51..82 -> lines("Some rain. Pack an umbrella.", "Some rain. Half a coat, then.", "Wet. Half a coat should do you.")
    d.high >= 25 -> lines("A hot day. Drink plenty of water.", "Hot. Complain by noon.", "Hot. You'll go the colour of my legs.")
    d.low <= 0 -> lines("A cold night. Watch for ice.", "Cold. Find the scraper.", "Frosty. Your windscreen looks better than you do.")
    d.code <= 1 -> lines("A sunny day. Enjoy it.", "Sun. I'll alert the papers.", "Sun. In Britain. I've alerted the papers.")
    else -> lines("A dry day.", "Dry. Try to contain yourself.", "Dry and dull. You'll fit right in.")
}

val radarLines = lines("Here's where the rain has been.", "I flew through it. Two stars.", "I flew through it. Two stars.", "That's rain. You're the dot. Work it out.")

fun airLines(index: Int): Lines =
    if (index <= 3) lines("The air is good. Enjoy it.", "Breathe in. It's free.", "Fresh. Apart from me.")
    else lines("The air could be better today.", "The air has texture today.", "I've smelled better bins.")

fun quakeLines(mag: Double): Lines =
    if (mag < 3) lines("A small one. Nothing to worry about.", "I've had stronger sneezes.", "I felt nothing. Story of my life.")
    else lines("A little shake.", "Tea may have rippled.", "Somebody drop something? Was it you?")

val noQuakeLines = lines("All quiet.", "The ground is staying put.", "Nothing. The ground's as lazy as you.")
