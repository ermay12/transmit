package app.transmit.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberOwnersTest {
    private fun saved(id: Long, name: String?, number: String = "+12025550143", photo: String? = null) = SavedNumber(id, "key$id", name, number, photo)

    private fun label(address: String, vararg matches: SavedNumber) = NumberOwners.label(NumberOwners.of(address, matches.toList())!!.names)

    @Test
    fun oneContactIsJustNamed() {
        val owners = NumberOwners.of("+12025550143", listOf(saved(1, "Ann Lee", photo = "p")))!!
        assertEquals("Ann Lee", NumberOwners.label(owners.names))
        assertEquals("p", owners.photo)
        assertEquals(1L, owners.first.contactId)
    }

    /** The bug: the inbox and a single lookup get the same rows in opposite orders, and each named its first. */
    @Test
    fun aSharedNumberNamesEveryContactWhateverTheOrder() {
        val ann = saved(797, "Ann Lee", "+12025550143", photo = "ann")
        val ben = saved(790, "Ben Roy", "+1 202-555-0143", photo = "ben")
        for (rows in listOf(listOf(ben, ann), listOf(ann, ann, ben))) {
            val owners = NumberOwners.of("+12025550143", rows)!!
            assertEquals("Ann Lee or Ben Roy", NumberOwners.label(owners.names))
            assertEquals(797L, owners.first.contactId)
            // Either's photo would say it's them.
            assertNull(owners.photo)
        }
        assertEquals("Ann Lee, Ben Roy or Cal Diaz", label("2025550143", ben, saved(3, "Cal Diaz"), ann))
    }

    @Test
    fun theSamePersonSavedTwiceIsOnePerson() {
        val owners = NumberOwners.of("+12025550143", listOf(saved(9, "ann lee ", photo = "p"), saved(2, "Ann Lee")))!!
        assertEquals(1, owners.names.size)
        assertEquals("p", owners.photo)
    }

    /** "555-0143" saved without its area code loosely matches, but someone has the whole number. */
    @Test
    fun theSameNumberCountsOverOneThatEndsAlike() {
        assertEquals("Ann Lee", label("+12025550143", saved(1, "Aaron", "555-0143"), saved(2, "Ann Lee")))
        assertEquals("Aaron", label("+12025550143", saved(1, "Aaron", "555-0143")))
    }

    @Test
    fun contactsWithoutANameAreLeftOutOfIt() {
        assertEquals("Ann Lee", label("+12025550143", saved(1, null), saved(2, "Ann Lee"), saved(3, " ")))
        assertNull(label("+12025550143", saved(1, null)))
        assertNull(NumberOwners.of("+12025550143", emptyList()))
    }

    @Test
    fun chatTitlesKeepASharedNumbersWholeNames() {
        val shared = ContactInfo("+12025550143", "Ann Lee or Ben Roy", null, null, sharedBy = listOf("Ann Lee", "Ben Roy"))
        val dee = ContactInfo("+12025550199", "Dee Fox", null, null)
        assertEquals("Ann Lee or Ben Roy", chatTitle(listOf(shared)))
        assertEquals("Ann Lee or Ben Roy, Dee", chatTitle(listOf(shared, dee)))
        assertEquals("Work", chatTitle(listOf(shared), customName = "Work"))
    }
}
