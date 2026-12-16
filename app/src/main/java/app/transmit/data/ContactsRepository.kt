package app.transmit.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import app.transmit.messaging.PhoneNumbers
import app.transmit.messaging.RcsAddresses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class ContactInfo(
    val address: String,
    /** Who it is. A number saved under several contacts names them all ("Ann or Ben"), as any could be meant. */
    val name: String?,
    val photoUri: Uri?,
    val lookupUri: Uri?,
    /** The names of the contacts sharing this number, when there's more than one. */
    val sharedBy: List<String> = emptyList(),
) {
    val isContact get() = lookupUri != null
    /** Formatting a number is slow enough to matter across a long conversation list, so it's done once. */
    val displayName: String by lazy { name ?: PhoneNumbers.format(address) }
    /**
     * For group titles: a contact's first name, or the whole number ("+1 555…" must not shrink to "+1"). Whole names
     * where a number is shared: first names alone could be the same, or pass for two people.
     */
    val shortName get() = if (sharedBy.isNotEmpty()) displayName else name?.substringBefore(' ') ?: displayName
}

/** A conversation's title: the user's name for it if set, else its people (first names in a group). */
fun chatTitle(people: List<ContactInfo>, customName: String? = null): String =
    customName?.takeIf { it.isNotBlank() } ?: people.joinToString(", ") { if (people.size > 1) it.shortName else it.displayName }

data class PhoneContact(
    val contactId: Long,
    val name: String,
    val number: String,
    val typeLabel: String,
    val photoUri: Uri?,
)

/**
 * Names and photos for numbers, from the address book and from Google Messages. With [fixedNames] (the reviewer demo's
 * people, by number), it names only those and never reads the address book.
 */
class ContactsRepository(private val context: Context, private val fixedNames: Map<String, String>? = null) {
    private val cache = ConcurrentHashMap<String, ContactInfo>()
    private val _version = MutableStateFlow(0)
    /** Bumps whenever the address book changes so UIs can re-resolve names. */
    val version: StateFlow<Int> = _version

    private var observing = false

    /** Names Google Messages knows for numbers that aren't in this phone's address book. */
    private val fallbackNames = ConcurrentHashMap<String, String>()

    /** Photos Google Messages has for people, used when the address book has none. */
    val profilePhotos = ProfilePhotos(context)

    /** Stores the phone's photos for these addresses; ones without a contact photo pick them up. */
    fun addPhotos(photos: List<Pair<String, ByteArray>>) {
        var changed = false
        for ((address, bytes) in photos) {
            val key = PhoneNumbers.matchKey(address)
            if (key.isBlank() || bytes.isEmpty() || !profilePhotos.save(key, bytes)) continue
            if (cache[key]?.let { it.photoUri == null || it.photoUri.scheme == "file" } == true) cache.remove(key)
            changed = true
        }
        if (changed) _version.value++
    }

    fun addNames(names: List<Pair<String, String>>) {
        var changed = false
        for ((address, name) in names) {
            if (address.isBlank() || name.isBlank() || PhoneNumbers.format(address) == name) continue
            val key = PhoneNumbers.matchKey(address)
            if (fallbackNames.put(key, name) != name) {
                if (cache[key]?.isContact == false) cache.remove(key)
                changed = true
            }
        }
        if (changed) _version.value++
    }

    fun canRead() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Contacts were just allowed: names found without the address book are looked up again in it. */
    fun accessGranted() {
        cache.clear()
        _version.value++
    }

    private fun observeIfNeeded() {
        if (observing || !canRead()) return
        observing = true
        context.contentResolver.registerContentObserver(
            ContactsContract.Contacts.CONTENT_URI, true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    cache.clear()
                    _version.value++
                }
            },
        )
    }

    /** Blocking lookup; call from a background thread. */
    fun lookup(address: String): ContactInfo {
        val key = PhoneNumbers.matchKey(address)
        fixedNames?.let { names -> return ContactInfo(address, names.entries.firstOrNull { PhoneNumbers.matchKey(it.key) == key }?.value, null, null) }
        cache[key]?.let { return it }
        observeIfNeeded()
        // An RCS stand-in address is no one's number: the address book could only match it by chance.
        val found = if (!canRead() || address.isBlank() || RcsAddresses.isStandIn(address)) {
            ContactInfo(address, null, null, null)
        } else {
            runCatching {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.LOOKUP_KEY, ContactsContract.PhoneLookup.DISPLAY_NAME,
                        ContactsContract.PhoneLookup.NUMBER, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
                    ),
                    null, null, null,
                )?.use { c ->
                    val matches = ArrayList<SavedNumber>()
                    while (c.moveToNext()) matches += SavedNumber(c.getLong(0), c.getString(1), c.getString(2), c.getString(3) ?: address, c.getString(4))
                    NumberOwners.of(address, matches)?.let { info(address, it) }
                }
            }.getOrNull() ?: ContactInfo(address, null, null, null)
        }
        val info = found.copy(name = found.name ?: fallbackNames[key], photoUri = found.photoUri ?: profilePhotos.photo(key))
        cache[key] = info
        return info
    }

    private fun info(address: String, owners: NumberOwners) = ContactInfo(
        address = address,
        name = NumberOwners.label(owners.names),
        photoUri = owners.photo?.let(Uri::parse),
        lookupUri = ContactsContract.Contacts.getLookupUri(owners.first.contactId, owners.first.lookupKey),
        sharedBy = owners.names.takeIf { it.size > 1 }.orEmpty(),
    )

    /**
     * Resolves many numbers with one read of the address book instead of a lookup each. Matches like
     * PhoneLookup: same last seven digits, then a loose caller-ID comparison. Names them as [lookup] does, or a chat's
     * name would depend on which came first. Blocking.
     */
    fun prefetch(addresses: Collection<String>) {
        if (fixedNames != null || !canRead()) return
        observeIfNeeded()
        val todo = addresses.filter { a ->
            a.isNotBlank() && a.none { it.isLetter() } && '@' !in a && !cache.containsKey(PhoneNumbers.matchKey(a))
        }.distinctBy { PhoneNumbers.matchKey(it) }
        if (todo.isEmpty()) return
        val index = HashMap<String, MutableList<SavedNumber>>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
        )
        runCatching {
            context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val number = c.getString(3) ?: continue
                    index.getOrPut(number.filter { it.isDigit() }.takeLast(7)) { mutableListOf() } +=
                        SavedNumber(c.getLong(0), c.getString(1), c.getString(2), number, c.getString(4))
                }
            }
        }.onFailure { return }
        for (a in todo) {
            val matches = index[a.filter { it.isDigit() }.takeLast(7)].orEmpty().filter { PhoneNumberUtils.compare(it.number, a) }
            val key = PhoneNumbers.matchKey(a)
            val found = NumberOwners.of(a, matches)?.let { info(a, it) } ?: ContactInfo(a, null, null, null)
            cache[key] = found.copy(name = found.name ?: fallbackNames[key], photoUri = found.photoUri ?: profilePhotos.photo(key))
        }
    }

    suspend fun lookupAll(addresses: Collection<String>): Map<String, ContactInfo> = withContext(Dispatchers.IO) {
        addresses.associateWith { lookup(it) }
    }

    suspend fun phoneContacts(): List<PhoneContact> = withContext(Dispatchers.IO) {
        if (fixedNames != null || !canRead()) return@withContext emptyList()
        val out = mutableListOf<PhoneContact>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC",
        )?.use { c ->
            val seen = HashSet<String>()
            while (c.moveToNext()) {
                val number = c.getString(2) ?: continue
                val contactId = c.getLong(0)
                if (!seen.add("$contactId:${PhoneNumbers.matchKey(number)}")) continue
                val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, c.getInt(3), c.getString(4)).toString()
                out += PhoneContact(contactId, c.getString(1) ?: number, number, label, c.getString(5)?.let(Uri::parse))
            }
        }
        out
    }
}
