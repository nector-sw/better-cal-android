package at.sw.bettercalendarm365.data

import java.time.Duration
import java.time.Instant
import at.sw.bettercalendarm365.R

data class BusyBlock(val start: Instant, val end: Instant, val status: String)
data class PersonSchedule(val address: String, val blocks: List<BusyBlock>?)

fun availabilityLabel(status: String) = when (status) {
    "tentative" -> R.string.fb_tentative
    "oof" -> R.string.fb_away
    "workingElsewhere" -> R.string.fb_elsewhere
    else -> R.string.fb_busy
}

fun commonFreeSlot(schedules: List<PersonSchedule>, from: Instant, until: Instant, minutes: Int): Instant? {
    require(minutes > 0)
    if (schedules.isEmpty() || schedules.any { it.blocks == null }) return null
    val length = Duration.ofMinutes(minutes.toLong())
    var candidate = from
    for (block in schedules.flatMap { it.blocks.orEmpty() }.sortedBy { it.start }) {
        if (block.status == "free" || block.end <= candidate || block.end <= block.start) continue
        if (candidate.plus(length) <= block.start) break
        candidate = maxOf(candidate, block.end)
    }
    return candidate.takeIf { it.plus(length) <= until }
}
