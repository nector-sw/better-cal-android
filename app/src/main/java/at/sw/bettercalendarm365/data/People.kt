package at.sw.bettercalendarm365.data

import java.util.Locale
import kotlinx.serialization.json.Json

data class EventContacts(val organizerName: String, val organizerAddress: String, val attendees: String)
data class Contact(val address: String, val name: String = "")

fun canonicalAddress(input: String) = input.trim().lowercase(Locale.ROOT)
private val addressPattern = Regex("""[\p{L}\p{N}!#\$%&'*+/=?^_`{|}~.-]+@[\p{L}\p{N}](?:[\p{L}\p{N}-]*[\p{L}\p{N}])?(?:\.[\p{L}\p{N}](?:[\p{L}\p{N}-]*[\p{L}\p{N}])?)+""")
fun validAddress(address: String) = address.length <= 254 && addressPattern.matches(address) &&
    !address.startsWith(".") && !address.contains("..") && !address.contains(".@")

fun rankedContacts(rows: List<EventContacts>): List<Contact> {
    val counts = mutableMapOf<String, Int>()
    val names = mutableMapOf<String, String>()
    for (row in rows) {
        val people = Json.decodeFromString<List<Attendee>>(row.attendees).map { Contact(it.address, it.name) } +
            Contact(row.organizerAddress, row.organizerName)
        val seen = mutableSetOf<String>()
        for (person in people) {
            val address = canonicalAddress(person.address)
            if (!validAddress(address)) continue
            if (person.name.isNotBlank()) names.putIfAbsent(address, person.name)
            if (seen.add(address)) counts[address] = counts.getOrDefault(address, 0) + 1
        }
    }
    return counts.keys.sortedWith(compareByDescending<String> { counts[it] }.thenBy { it })
        .map { Contact(it, names[it].orEmpty()) }
}

fun personCalendar(key: String, contact: Contact): CalendarRow {
    val address = canonicalAddress(contact.address)
    require(validAddress(address))
    val colors = listOf("#388b79", "#886bbc", "#ce7935", "#4288ae", "#bf6185", "#78953e")
    return CalendarRow(key, "person:$address", contact.name.ifBlank { address },
        colors[Math.floorMod(address.hashCode(), colors.size)], false, false, true, isPerson = true)
}
val CalendarRow.personAddress get() = id.removePrefix("person:")
