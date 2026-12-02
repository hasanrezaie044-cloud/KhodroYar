package com.khodroyar.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPersonalRedactionTest {
    @Test fun phoneNumbersInAllCommonFormsAreMasked() {
        for (phone in listOf("09121234567", "0912 123 4567", "0912-123-4567", "+989121234567", "۰۹۱۲۱۲۳۴۵۶۷", "03133334444")) {
            val out = AiTextSafety.redactPersonal("تعمیرکار: $phone لطفاً")
            assertFalse("$phone leaked: $out", out.contains(phone))
            assertTrue(out.contains("[شماره تلفن پنهان شد]"))
        }
    }

    @Test fun emailCardAndIbanAreMasked() {
        val out = AiTextSafety.redactPersonal("ایمیل ali.r@example.co.ir کارت 6037-9911-2233-4455 شبا IR12 0170 0000 0012 3456 7890 01")
        assertFalse(out.contains("example.co.ir")); assertFalse(out.contains("4455")); assertFalse(out.contains("7890"))
        assertTrue(out.contains("[ایمیل پنهان شد]")); assertTrue(out.contains("[شمارهٔ کارت پنهان شد]")); assertTrue(out.contains("[شبا پنهان شد]"))
    }

    @Test fun ordinaryVehicleDataIsUntouched() {
        val text = "کیلومتر 125430، مبلغ 2,500,000 ریال، تاریخ ۱۴۰۵/۰۸/۲۵، پلاک ۱۲ب۳۴۵، روغن 4 لیتر، 1405/08/25"
        assertEquals(text, AiTextSafety.redactPersonal(text))
    }

    @Test fun fastOcrKeysAreTreatedAsCredentials() {
        assertTrue(AiTextSafety.containsCredential("fok_abcDEF123456"))
        assertFalse(AiTextSafety.redact("key fok_abcDEF123456").contains("fok_abc"))
    }
}
