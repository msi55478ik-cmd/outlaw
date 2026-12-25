package com.jarves.mh.outlaw.connect

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.builtin.BuiltinTool
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.tools.ApprovalKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 0.2.0 AC3: the runtime permission, asked by the open screen at the moment of use (never at install, never in the
 * background). The activity sets [asker]; with no screen open the answer is « no » and the tool says so to the agent.
 */
object PhonePermissions {
    @Volatile var asker: (suspend (String) -> Boolean)? = null
    /** Gauntlet R3 (code S1): true only while Outlaw is on screen (STARTED) — Android blocks a screen opened otherwise. */
    @Volatile var onScreen: () -> Boolean = { false }
}

/** What the phone tools read and open (the app passes the device; tests a fake). Writes go through the system's own screens. */
interface PhoneData {
    fun granted(permission: String): Boolean
    suspend fun ask(permission: String): Boolean
    data class Event(val title: String, val begin: Long, val end: Long, val location: String)
    data class Contact(val name: String, val phones: List<String>, val emails: List<String>)
    fun events(fromMillis: Long, toMillis: Long, max: Int): List<Event>
    fun contacts(query: String, max: Int): List<Contact>
    /** Opens the calendar's own « new event » screen, filled in (no write permission: the person saves it there). */
    fun openNewEvent(title: String, begin: Long, end: Long, location: String): Boolean
    /** Opens the contacts app's own « new contact » screen, filled in. */
    fun openNewContact(name: String, phone: String, email: String): Boolean
    /** The clock app's alarm (AlarmClock.ACTION_SET_ALARM): never an exact alarm of Outlaw's own. */
    fun setAlarm(hour: Int, minute: Int, label: String): Boolean

    class Device(private val context: Context) : PhoneData {
        override fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        override suspend fun ask(permission: String): Boolean = PhonePermissions.asker?.invoke(permission) ?: false

        override fun events(fromMillis: Long, toMillis: Long, max: Int): List<Event> {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                android.content.ContentUris.appendId(it, fromMillis); android.content.ContentUris.appendId(it, toMillis)
            }.build()
            val cols = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.EVENT_LOCATION)
            return context.contentResolver.query(uri, cols, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                buildList { while (c.moveToNext() && size < max) add(Event(c.getString(0).orEmpty(), c.getLong(1), c.getLong(2), c.getString(3).orEmpty())) }
            }.orEmpty()
        }

        override fun contacts(query: String, max: Int): List<Contact> {
            val uri = android.net.Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, android.net.Uri.encode(query))
            val r = context.contentResolver
            return r.query(uri, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null)?.use { c ->
                buildList {
                    while (c.moveToNext() && size < max) {
                        val id = c.getString(0)
                        val phones = r.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                            ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?", arrayOf(id), null)?.use { p -> buildList { while (p.moveToNext()) add(p.getString(0).orEmpty()) } }.orEmpty()
                        val mails = r.query(ContactsContract.CommonDataKinds.Email.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                            ContactsContract.CommonDataKinds.Email.CONTACT_ID + " = ?", arrayOf(id), null)?.use { p -> buildList { while (p.moveToNext()) add(p.getString(0).orEmpty()) } }.orEmpty()
                        add(Contact(c.getString(1).orEmpty(), phones.distinct().take(3), mails.distinct().take(3)))
                    }
                }
            }.orEmpty()
        }

        // Gauntlet R2 (code S5): Android blocks a screen opened from the background without saying so — the phone's
        // screen is opened only while Outlaw is on screen (the same signal as the permission asker), else the tool says
        // it could not, honestly.
        private fun open(intent: Intent): Boolean =
            PhonePermissions.onScreen() && runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)

        override fun openNewEvent(title: String, begin: Long, end: Long, location: String) = open(
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, location),
        )

        override fun openNewContact(name: String, phone: String, email: String) = open(
            Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
                .putExtra(ContactsContract.Intents.Insert.NAME, name)
                .putExtra(ContactsContract.Intents.Insert.PHONE, phone)
                .putExtra(ContactsContract.Intents.Insert.EMAIL, email),
        )

        override fun setAlarm(hour: Int, minute: Int, label: String) = open(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, false),
        )
    }
}

/**
 * 0.2.0 AC3: the phone's calendar, contacts and alarms for the agents (`mcp__telephone__*`). Every read and every write is
 * NETWORK (what is read goes to the model): an approval card in the chat for each call, never « Toujours », never
 * remembered. A read needs its runtime permission, asked only at that moment, after the card's « Oui »; a write opens
 * the system's own screen filled in (no write permission), the alarm is the clock app's (no exact alarm of Outlaw's).
 */
object PhoneTools {
    const val SERVER = "telephone"
    val READ_PERMISSIONS = mapOf("calendar_read" to Manifest.permission.READ_CALENDAR, "contacts_find" to Manifest.permission.READ_CONTACTS)

    /** 0.2.3: + « Contrôle du téléphone » (read the screen, tap, type, scroll, back/home), each action asked. */
    fun forApp(context: Context): List<Tool> =
        tools(PhoneData.Device(context.applicationContext)) + PhoneControl.tools(DevicePhoneScreen(context.applicationContext))

    fun tools(d: PhoneData, now: () -> Long = System::currentTimeMillis): List<Tool> =
        listOf(CalendarRead(d, now), CalendarAdd(d), ContactsFind(d), ContactAdd(d), AlarmSet(d))

    private abstract class PhoneTool(val d: PhoneData, tool: String, description: String, schema: String) :
        BuiltinTool(SERVER, tool, description, schema, ToolAccess.NETWORK) {
        abstract fun label(a: Args?): String
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
            ApprovalPreview(ApprovalKind.OTHER, com.jarves.mh.outlaw.vault.VaultMask.scrub(label(args(call))), com.jarves.mh.outlaw.vault.VaultMask.scrub(call.argumentsJson.take(400)), canAlwaysAllow = false)
        /** The runtime permission, asked now (after the card's « Oui »), or null when it is refused. */
        protected suspend fun permitted(permission: String): Boolean = d.granted(permission) || (d.ask(permission) && d.granted(permission))
        protected fun ok(text: String, summary: String) = ToolOutcome(text, summary)
    }

    private fun day(ms: Long) = SimpleDateFormat("EEE d MMM HH:mm", Locale.FRENCH).format(Date(ms))
    /** « 2026-11-05T14:30 » or « 2026-11-05 14:30[:00] », local time (the T is read as a space). */
    private fun iso(s: String?): Long? = s?.trim()?.replace("T", " ")?.takeIf { it.isNotEmpty() }?.let { v ->
        listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss").firstNotNullOfOrNull { f ->
            runCatching { SimpleDateFormat(f, Locale.ROOT).apply { isLenient = false }.parse(v)?.time }.getOrNull()
        }
    }

    private class CalendarRead(d: PhoneData, val now: () -> Long) : PhoneTool(d, "calendar_read", "Read the events of the phone's own calendar for the next days (asks the person first).",
        objectSchema(listOf("days" to intProp("1-30, default 7"), "max" to intProp("1-50, default 20")))) {
        override fun label(a: Args?) = "Lire ton agenda · " + ((a?.int("days") ?: 7).coerceIn(1, 30)) + " j"
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!permitted(Manifest.permission.READ_CALENDAR)) return err("the person did not allow the calendar (ask again later, from the open app)")
            val a = args(call)
            val from = now()
            val list = d.events(from, from + (a?.int("days") ?: 7).coerceIn(1, 30) * 86_400_000L, (a?.int("max") ?: 20).coerceIn(1, 50))
            if (list.isEmpty()) return ok("no event", "agenda : 0")
            return ok(list.joinToString("\n") { e -> day(e.begin) + " → " + day(e.end) + " | " + e.title + (if (e.location.isNotBlank()) " | " + e.location else "") }, "agenda : ${list.size}")
        }
    }

    private class CalendarAdd(d: PhoneData) : PhoneTool(d, "calendar_add", "Add an event to the phone's calendar: opens the calendar's new-event screen filled in; the person saves it there.",
        objectSchema(listOf("title" to stringProp("Title"), "start" to stringProp("yyyy-MM-ddTHH:mm, local time"), "end" to stringProp("yyyy-MM-ddTHH:mm (default start + 1 h)"), "location" to stringProp("Place (optional)")), listOf("title", "start"))) {
        override fun label(a: Args?) = "Ajouter à ton agenda · " + a?.str("title").orEmpty().take(60) + (iso(a?.str("start"))?.let { " · " + day(it) } ?: "")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"title":"Dentiste","start":"2026-11-05T14:30"}""")
            val title = a.str("title")?.trim().orEmpty().ifEmpty { return bad("title is missing", """{"title":"Dentiste","start":"2026-11-05T14:30"}""") }
            val start = iso(a.str("start")) ?: return bad("start must be yyyy-MM-ddTHH:mm", """{"title":"Dentiste","start":"2026-11-05T14:30"}""")
            val end = iso(a.str("end"))?.takeIf { it > start } ?: (start + 3_600_000L)
            return if (d.openNewEvent(title, start, end, a.str("location").orEmpty())) ok("the calendar's new-event screen is open, filled in; the person saves it", "agenda : ouvert")
            else err("could not open the phone's calendar app: it may be missing (or Outlaw is not on screen: ask the person to open Outlaw, then try again)")
        }
    }

    private class ContactsFind(d: PhoneData) : PhoneTool(d, "contacts_find", "Find people in the phone's contacts by name (asks the person first). Returns names, numbers and e-mails.",
        objectSchema(listOf("query" to stringProp("A name or part of it"), "max" to intProp("1-10, default 5")), listOf("query"))) {
        override fun label(a: Args?) = "Chercher dans tes contacts · " + a?.str("query").orEmpty().take(40)
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val q = args(call)?.str("query")?.trim().orEmpty().ifEmpty { return bad("query is missing", """{"query":"Awa"}""") }
            if (!permitted(Manifest.permission.READ_CONTACTS)) return err("the person did not allow the contacts (ask again later, from the open app)")
            val list = d.contacts(q, (args(call)?.int("max") ?: 5).coerceIn(1, 10))
            if (list.isEmpty()) return ok("nobody found", "contacts : 0")
            return ok(list.joinToString("\n") { c -> c.name + (if (c.phones.isNotEmpty()) " | " + c.phones.joinToString(", ") else "") + (if (c.emails.isNotEmpty()) " | " + c.emails.joinToString(", ") else "") }, "contacts : ${list.size}")
        }
    }

    private class ContactAdd(d: PhoneData) : PhoneTool(d, "contact_add", "Add a contact: opens the contacts app's new-contact screen filled in; the person saves it there.",
        objectSchema(listOf("name" to stringProp("Full name"), "phone" to stringProp("Number (optional)"), "email" to stringProp("E-mail (optional)")), listOf("name"))) {
        override fun label(a: Args?) = "Ajouter un contact · " + a?.str("name").orEmpty().take(60)
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"name":"Awa Koné","phone":"+225…"}""")
            val name = a.str("name")?.trim().orEmpty().ifEmpty { return bad("name is missing", """{"name":"Awa Koné"}""") }
            return if (d.openNewContact(name, a.str("phone").orEmpty(), a.str("email").orEmpty())) ok("the new-contact screen is open, filled in; the person saves it", "contact : ouvert")
            else err("could not open the phone's contacts app: it may be missing (or Outlaw is not on screen: ask the person to open Outlaw, then try again)")
        }
    }

    private class AlarmSet(d: PhoneData) : PhoneTool(d, "alarm_set", "Set an alarm in the phone's clock app (hour 0-23, minute 0-59).",
        objectSchema(listOf("hour" to intProp("0-23"), "minute" to intProp("0-59"), "label" to stringProp("Label (optional)")), listOf("hour", "minute"))) {
        override fun label(a: Args?) = "Régler une alarme · " + String.format(Locale.ROOT, "%02d:%02d", a?.int("hour") ?: 0, a?.int("minute") ?: 0) +
            (a?.str("label")?.takeIf { it.isNotBlank() }?.let { " · " + it.take(40) } ?: "")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"hour":7,"minute":30}""")
            val h = a.int("hour")?.takeIf { it in 0..23 } ?: return bad("hour must be 0-23", """{"hour":7,"minute":30}""")
            val m = a.int("minute")?.takeIf { it in 0..59 } ?: return bad("minute must be 0-59", """{"hour":7,"minute":30}""")
            return if (d.setAlarm(h, m, a.str("label").orEmpty())) ok("the clock app has the alarm filled in (on some phones the person confirms it there)", "alarme : " + String.format(Locale.ROOT, "%02d:%02d", h, m))
            else err("could not open the phone's clock app: it may be missing (or Outlaw is not on screen: ask the person to open Outlaw, then try again)")
        }
    }
}
