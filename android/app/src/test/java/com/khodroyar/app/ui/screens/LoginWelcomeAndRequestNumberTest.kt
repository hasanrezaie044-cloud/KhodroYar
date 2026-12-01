package com.khodroyar.app.ui.screens

import com.khodroyar.app.ui.components.digitsOnly
import com.khodroyar.app.ui.components.requestNumberChars
import org.junit.Assert.*
import org.junit.Test

class LoginWelcomeAndRequestNumberTest {
    @Test fun greetingFollowsTheHourOfTheDay() {
        assertEquals(LoginGreeting.NIGHT, LoginGreeting.forHour(0))
        assertEquals(LoginGreeting.NIGHT, LoginGreeting.forHour(4))
        assertEquals(LoginGreeting.MORNING, LoginGreeting.forHour(5))
        assertEquals(LoginGreeting.MORNING, LoginGreeting.forHour(11))
        assertEquals(LoginGreeting.NOON, LoginGreeting.forHour(12))
        assertEquals(LoginGreeting.NOON, LoginGreeting.forHour(14))
        assertEquals(LoginGreeting.AFTERNOON, LoginGreeting.forHour(15))
        assertEquals(LoginGreeting.AFTERNOON, LoginGreeting.forHour(18))
        assertEquals(LoginGreeting.NIGHT, LoginGreeting.forHour(19))
        assertEquals(LoginGreeting.NIGHT, LoginGreeting.forHour(23))
        assertEquals("عصر بخیر", LoginGreeting.AFTERNOON.text)
    }

    @Test fun avatarInitialComesFromTheProfileNameOnly() {
        assertEquals("ح", welcomeInitial("حسن"))
        assertEquals("ح", welcomeInitial("  حسن  "))
        assertEquals("A", welcomeInitial("ali"))
        assertNull(welcomeInitial(""))
        assertNull(welcomeInitial("   "))
        // A surrogate pair stays whole instead of being cut in half.
        assertEquals("\uD83D\uDE97", welcomeInitial("\uD83D\uDE97x"))
    }

    @Test fun personalWelcomeStaysLongEnoughToReadAndNamelessUnlockStaysFast() {
        assertEquals(1200L, loginSuccessHoldMs("حسن"))
        assertEquals(320L, loginSuccessHoldMs(""))
        assertEquals(320L, loginSuccessHoldMs("  "))
    }

    @Test fun requestNumberKeepsDigitsLettersAndSeparators() {
        assertEquals("1405", "۱۴۰۵".requestNumberChars())
        assertEquals("1405", "١٤٠٥".requestNumberChars())
        assertEquals("1405ب/A7", "1405ب/A 7".requestNumberChars())
        assertEquals("AB-12", "AB-12".requestNumberChars())
        assertEquals("12", "1.2,".requestNumberChars())
        assertEquals("123456789012", "1234567890123456".requestNumberChars())
        assertEquals("ab", "abc".requestNumberChars(2))
        assertEquals("", "".requestNumberChars())
    }

    @Test fun existingDigitOnlyRequestNumbersEditUnchanged() {
        listOf("", "1", "98765", "140312345678").forEach { stored ->
            assertEquals(stored.digitsOnly().take(12), stored.requestNumberChars(12))
        }
    }
}
