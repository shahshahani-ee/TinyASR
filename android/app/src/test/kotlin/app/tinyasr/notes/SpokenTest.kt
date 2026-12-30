package app.tinyasr.notes

import app.tinyasr.notes.todo.Found
import app.tinyasr.notes.todo.Spoken
import app.tinyasr.notes.todo.persianDate
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenTest {
    /** A Tuesday morning; in the Persian calendar the 8th of Dey 1405. */
    private val now = LocalDateTime.of(2026, 12, 29, 10, 0)

    private fun read(language: String, text: String, at: LocalDateTime = now) = Spoken.read(text, language, at)

    /** One reminder: its text and time. */
    private fun assertReminder(language: String, said: String, text: String, time: String?, at: LocalDateTime = now) =
        assertEquals(said, listOf(Found(null, text, time?.let(LocalDateTime::parse))), read(language, said, at))

    private fun en(said: String, text: String, time: String?, at: LocalDateTime = now) = assertReminder("en", said, text, time, at)

    private fun fa(said: String, text: String, time: String?, at: LocalDateTime = now) = assertReminder("fa", said, text, time, at)

    @Test
    fun `english reminders`() {
        en("Remind me tomorrow at 5 to call Ali.", "Call Ali", "2026-12-30T17:00")
        en("Remind me to call Ali tomorrow at five thirty about the car.", "Call Ali about the car", "2026-12-30T17:30")
        en("Remind me tomorrow to call Ali at 5 p.m.", "Call Ali", "2026-12-30T17:00")
        en("I had a long day. Tomorrow at 8, remind me to buy milk. Then I slept.", "Buy milk", "2026-12-30T08:00")
        en("Okay, set a reminder for Friday at 11:15 to pay the rent", "Pay the rent", "2027-01-01T11:15")
        en("Don't forget to water the plants tonight.", "Water the plants", "2026-12-29T20:00")
        en("Can you remind me to call Ali?", "Call Ali", null)
        en("Call the bank, remind me tomorrow morning.", "Call the bank", "2026-12-30T09:00")
        en("Remind me tomorrow at 5. Call Ali.", "Call Ali", "2026-12-30T17:00")
        en("Remind me to call Ali. Tomorrow at 5.", "Call Ali", "2026-12-30T17:00")
    }

    @Test
    fun `dots that don't end a sentence, and one that does`() {
        en("Remind me to call Ali at 5 p.m. Then I slept.", "Call Ali", "2026-12-29T17:00")
        en("Remind me to call Dr. Smith tomorrow at 5.", "Call Dr. Smith", "2026-12-30T17:00")
        en("Remind me tomorrow at 5 p.m. to call Ali.", "Call Ali", "2026-12-30T17:00")
        en("Remind me tomorrow at 5 p.m. Call Ali.", "Call Ali", "2026-12-30T17:00")
    }

    @Test
    fun `numbers beyond any plan are not times`() {
        en("Remind me in 1000000000 months to call Ali", "In 1000000000 months to call Ali", null)
        assertEquals(1, read("fa", "یادم بنداز 1000000000 ماه دیگه به علی زنگ بزنم").size)
        assertEquals(1, read("en", "Remind me at 99:99 or 99999999999 to call Ali").size)
    }

    @Test
    fun `english times`() {
        fun time(said: String, time: String?, at: LocalDateTime = now) = en("Remind me $said to call Ali", "Call Ali", time, at)
        time("in 10 minutes", "2026-12-29T10:10")
        time("in half an hour", "2026-12-29T10:30")
        time("in an hour and a half", "2026-12-29T11:30")
        time("in two hours", "2026-12-29T12:00")
        time("in three days", "2027-01-01T09:00")
        time("at half past six", "2026-12-29T18:30")
        time("at quarter to six", "2026-12-29T17:45")
        time("at ten past 7", "2026-12-29T19:10")
        time("at 6 in the morning", "2026-12-30T06:00")
        time("at noon", "2026-12-29T12:00")
        time("at 19:30", "2026-12-29T19:30")
        time("at 9", "2026-12-29T21:00")
        time("at 5", "2026-12-30T17:00", now.withHour(20))
        time("tomorrow at 12", "2026-12-30T12:00")
        time("tonight at 12", "2026-12-30T00:00")
        time("next week", "2027-01-05T09:00")
        time("next Friday", "2027-01-08T09:00")
        time("on Tuesday", "2027-01-05T09:00")
        time("on January 5th at 3 pm", "2027-01-05T15:00")
        time("on the fifth of March", "2027-03-05T09:00")
        time("the day after tomorrow", "2026-12-31T09:00")
        time("today", null)
        time("today at 9 am", null)
    }

    @Test
    fun `without a time there is only the task`() {
        en("Remind me to buy 5 apples", "Buy 5 apples", null)
        fa("یادم بنداز نون بخرم", "نون بخرم", null)
    }

    @Test
    fun `persian reminders`() {
        fa("فردا ساعت ۵ یادم بنداز به علی زنگ بزنم.", "به علی زنگ بزنم", "2026-12-30T17:00")
        fa("یادم بنداز فردا ساعت پنج و نیم به علی زنگ بزنم", "به علی زنگ بزنم", "2026-12-30T17:30")
        fa("یادم بنداز که به علی زنگ بزنم فردا ساعت 5.", "به علی زنگ بزنم", "2026-12-30T17:00")
        fa("فردا صبح زنگ زدن به بانک رو یادم بنداز.", "زنگ زدن به بانک", "2026-12-30T09:00")
        fa("امروز خیلی خسته‌ام. لطفاً بهم یادآوری کن پس‌فردا قسط رو بدم. تموم.", "قسط رو بدم", "2026-12-31T09:00")
        fa("یادم باشه جمعه ساعت ده صبح برم بازار", "برم بازار", "2027-01-01T10:00")
        fa("یادم بنداز اول می‌رم بانک", "اول می‌رم بانک", null)
        fa("فردا ساعت ۵ یادم بنداز. به علی زنگ بزنم.", "به علی زنگ بزنم", "2026-12-30T17:00")
    }

    @Test
    fun `persian times`() {
        fun time(said: String, time: String?, at: LocalDateTime = now) = fa("یادم بنداز $said به علی زنگ بزنم", "به علی زنگ بزنم", time, at)
        time("ده دقیقه دیگه", "2026-12-29T10:10")
        time("نیم ساعت دیگه", "2026-12-29T10:30")
        time("نیم‌ساعت دیگر", "2026-12-29T10:30")
        time("یک ساعت و نیم دیگه", "2026-12-29T11:30")
        time("یه ربع دیگه", "2026-12-29T10:15")
        time("دو ساعت دیگه", "2026-12-29T12:00")
        time("سه روز دیگه ساعت ۴", "2027-01-01T16:00")
        time("ساعت شش و ربع", "2026-12-29T18:15")
        time("یه ربع به شش", "2026-12-29T17:45")
        time("ساعت بیست و یک", "2026-12-29T21:00")
        time("ساعت پنج و بیست دقیقه", "2026-12-29T17:20")
        time("فردا ساعت ۷ صبح", "2026-12-30T07:00")
        time("فردا ساعت ۸ شب", "2026-12-30T20:00")
        time("فردا ساعت سه بعد از ظهر", "2026-12-30T15:00")
        time("امشب", "2026-12-29T20:00")
        time("امشب ساعت ۹", "2026-12-29T21:00")
        time("سه‌شنبه ساعت ۱۱", "2027-01-05T11:00")
        time("پنجشنبه عصر", "2026-12-31T17:00")
        time("پنج شنبه عصر", "2026-12-31T17:00")
        time("شنبه‌ی هفته‌ی بعد", "2027-01-02T09:00")
        time("هفته بعد", "2027-01-05T09:00")
        time("۱۵ دی ساعت ۳", "2027-01-05T15:00")
        time("پانزدهم دی ماه", "2027-01-05T09:00")
        time("اول بهمن", "2027-01-21T09:00")
        time("پنجم فروردین", "2027-03-25T09:00")
    }

    @Test
    fun `several reminders`() {
        assertEquals(
            listOf(
                Found(null, "Call Ali", LocalDateTime.parse("2026-12-30T17:00")),
                Found(null, "Buy milk", null),
            ),
            read("en", "Remind me tomorrow at 5 to call Ali and remind me to buy milk"),
        )
    }

    @Test
    fun `lists`() {
        fun assertList(language: String, said: String, name: String, vararg items: String) =
            assertEquals(said, items.map { Found(name, it, null) }, read(language, said))
        assertList("en", "Shopping list: milk, bread and eggs.", "Shopping list", "Milk", "Bread", "Eggs")
        assertList("en", "My shopping list is milk, mac and cheese, eggs", "Shopping list", "Milk", "Mac and cheese", "Eggs")
        assertList("en", "Shopping list. Milk. Bread. Olive oil. After that I went home and slept.", "Shopping list", "Milk", "Bread", "Olive oil")
        assertList("en", "To-do list for tomorrow: call the bank, pay the rent.", "To-do list for tomorrow", "Call the bank", "Pay the rent")
        assertList("fa", "لیست خرید: شیر، نون و تخم‌مرغ.", "لیست خرید", "شیر", "نون", "تخم‌مرغ")
        assertList("fa", "لیست خرید شیر و نون و پنیر", "لیست خرید", "شیر", "نون", "پنیر")
        assertList("fa", "لیست کارهای فردا: زنگ به بانک، پرداخت قسط", "لیست کارهای فردا", "زنگ به بانک", "پرداخت قسط")
    }

    @Test
    fun `ordinary speech stays a note`() {
        fun assertNothing(language: String, said: String) = assertEquals(said, emptyList<Found>(), read(language, said))
        assertNothing("en", "I saw them tomorrow at 5, and that reminds me of summer.")
        assertNothing("en", "I forgot the shopping list at home, and then I went back, and it rained.")
        assertNothing("en", "The shopping list is on the table, and the keys too.")
        assertNothing("en", "They always remind me to eat.")
        assertNothing("en", "You remind me of my brother.")
        assertNothing("en", "That will remind me of tomorrow.")
        assertNothing("en", "We don't forget our friends.")
        assertNothing("en", "Remind me when I get home.")
        assertNothing("en", "Shopping list.")
        assertNothing("fa", "فردا ساعت ۵ می‌رم خونه، یادم افتاد که دیر شده.")
        assertNothing("fa", "لیست خرید رو خونه جا گذاشتم.")
        assertNothing("de", "Remind me tomorrow")
        assertNothing("en", "")
        assertNothing("en", "Remind me.")
    }

    @Test
    fun `persian calendar`() {
        assertEquals(LocalDate.of(2024, 3, 20), persianDate(1403, 1, 1))
        assertEquals(LocalDate.of(2025, 3, 20), persianDate(1403, 12, 30))
        assertEquals(LocalDate.of(2025, 3, 21), persianDate(1404, 1, 1))
        assertEquals(LocalDate.of(2026, 3, 21), persianDate(1405, 1, 1))
        assertEquals(LocalDate.of(2029, 3, 20), persianDate(1408, 1, 1))
        assertNull(persianDate(1405, 12, 30))
        assertNull(persianDate(1405, 7, 31))
    }
}
