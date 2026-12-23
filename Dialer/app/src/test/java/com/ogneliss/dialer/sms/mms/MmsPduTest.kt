package com.ogneliss.dialer.sms.mms

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Кодек MMS (2.0.0): уведомление, скачанное сообщение, отправка
 * и «получено». Байты собраны по OMA-TS-MMS_ENC 1.2 вручную —
 * так, как их присылает центр MMS.
 */
class MmsPduTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun text(s: String) = s.toByteArray(Charsets.UTF_8) + byteArrayOf(0)

    @Test
    fun parseMessage_rejectsTruncatedExtendedHeaderValue() {
        val pdu = bytes(0x8C, 0x80, 0xFF, 0x1F, 0x03, 0xAA, 0xBB)

        assertNull(MmsPdu.parseMessage(pdu))
    }

    @Test
    fun parseMessage_rejectsUintvarLongerThanFiveBytes() {
        val pdu = bytes(
            0x8C, 0x80, 0xFF, 0x1F,
            0x80, 0x80, 0x80, 0x80, 0x80, 0x00
        )

        assertNull(MmsPdu.parseMessage(pdu))
    }

    @Test
    fun parseMessage_rejectsUintvarExceeding32Bits() {
        val pdu = bytes(
            0x8C, 0x80, 0xFF, 0x1F,
            0x90, 0x80, 0x80, 0x80, 0x00
        )

        assertNull(MmsPdu.parseMessage(pdu))
    }

    /** Уведомление: тип, транзакция, версия, от кого, класс, размер, срок, адрес. */
    private fun notification(expiry: ByteArray = bytes(0x88, 0x05, 0x81, 0x03, 0x02, 0xA3, 0x00)): ByteArray {
        val from = "+79001234567/TYPE=PLMN"
        val fromValue = bytes(0x80) + text(from)
        return bytes(0x8C, 0x82) +
            bytes(0x98) + text("T42") +
            bytes(0x8D, 0x92) +
            bytes(0x89, fromValue.size) + fromValue +
            bytes(0x8A, 0x80) +
            bytes(0x8E, 0x02, 0x30, 0x39) +
            expiry +
            bytes(0x83) + text("http://mmsc.example/abc")
    }

    @Test
    fun parseNotification_preservesAbsoluteExpiry() {
        val timestamp = 0x654F1A80L
        val expiry = bytes(0x88, 0x06, 0x80, 0x04, 0x65, 0x4F, 0x1A, 0x80)

        val n = MmsPdu.parseNotification(notification(expiry))

        assertNotNull(n)
        assertEquals(timestamp, n!!.expirySeconds)
    }

    @Test
    fun `уведомление — адрес скачивания, отправитель, размер`() {
        val n = MmsPdu.parseNotification(notification())
        assertNotNull(n)
        n!!
        assertEquals("T42", n.transactionId)
        assertEquals("http://mmsc.example/abc", n.contentLocation)
        assertEquals("+79001234567", n.from)
        assertEquals(12345L, n.size)
        assertEquals(172800L, n.expirySeconds)
        assertEquals("personal", n.messageClass)
    }

    @Test
    fun `неизвестный заголовок пропускается, а не ломает разбор`() {
        // Перед адресом — X-Mms-Store (0xA2, байт) и заголовок приложения
        val extra = bytes(0xA2, 0x80) + text("X-Custom") + text("value")
        val pdu = notification()
        val cut = pdu.size - text("http://mmsc.example/abc").size - 1
        val patched = pdu.copyOfRange(0, cut) + extra + pdu.copyOfRange(cut, pdu.size)
        assertEquals("http://mmsc.example/abc", MmsPdu.parseNotification(patched)?.contentLocation)
    }

    @Test
    fun `не уведомление и мусор — null`() {
        assertNull(MmsPdu.parseNotification(bytes(0x8C, 0x84)))
        assertNull(MmsPdu.parseNotification(ByteArray(0)))
        assertNull(MmsPdu.parseNotification(bytes(0x8C)))
        assertNull(MmsPdu.parseMessage(bytes(0x31, 0x32)))
    }

    @Test
    fun `отправка — получатели, SMIL, картинка и текст по-русски`() {
        val image = MmsPdu.Part("image/jpeg", byteArrayOf(1, 2, 3, 4, 5), name = "photo.jpg")
        val pdu = MmsPdu.composeSendReq(
            to = listOf("+7 900 123-45-67", "+79007654321"),
            text = "Привет, это MMS",
            attachments = listOf(image),
            transactionId = "tx-1"
        )
        val m = MmsPdu.parseMessage(pdu)
        assertNotNull(m)
        m!!
        assertEquals(MmsPdu.TYPE_SEND_REQ, m.type)
        assertEquals("tx-1", m.transactionId)
        assertEquals(listOf("+79001234567", "+79007654321"), m.to)
        assertNull(m.from)
        assertEquals(MmsPdu.CT_MULTIPART_RELATED, m.contentType)
        assertEquals(3, m.parts.size)
        assertTrue(m.parts[0].isSmil)
        assertTrue(m.parts[0].decoded().contains("image0.jpg"))
        assertEquals("photo.jpg", m.parts[1].name)
        assertEquals("image/jpeg", m.parts[1].contentType)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), m.parts[1].data)
        assertEquals("<image0>", m.parts[1].contentId)
        assertEquals("Привет, это MMS", m.bodyText())
    }

    @Test
    fun `скачанное сообщение — отправитель, тема, части`() {
        // Собираем как отправку и меняем тип на m-retrieve-conf, вставив
        // отправителя и тему — так выглядит скачанное MMS
        val send = MmsPdu.composeSendReq(listOf("+79001234567"), "Текст", emptyList(), "tx-2")
        val from = bytes(0x80) + text("+79005556677/TYPE=PLMN")
        val subject = bytes(0x96) + text("Тема")
        val date = bytes(0x85, 0x04, 0x65, 0x4F, 0x1A, 0x80)
        val retrieve = bytes(0x8C, 0x84) + bytes(0x8B) + text("msg-1") + date +
            bytes(0x89, from.size) + from + subject + send.copyOfRange(2, send.size)
        val m = MmsPdu.parseMessage(retrieve)!!
        assertEquals(MmsPdu.TYPE_RETRIEVE_CONF, m.type)
        assertEquals("msg-1", m.messageId)
        assertEquals("+79005556677", m.from)
        assertEquals("Тема", m.subject)
        assertEquals(0x654F1A80L, m.dateSeconds)
        assertEquals("Текст", m.bodyText())
        assertEquals(2, m.parts.size) // SMIL и текст
    }

    @Test
    fun parseMessage_readsIndependentRetrieveConfFixtureWithReorderedHeaders() {
        val from = bytes(0x80) + text("+15551234567/TYPE=PLMN")

        val pdu = bytes(
            0x8C, 0x84,
            0x85, 0x04, 0x65, 0x4F, 0x1A, 0x80,
            0x8B
        ) + text("fixture-42") +
            bytes(0x89, from.size) + from +
            bytes(0x96) + text("Independent fixture") +
            bytes(0x84, 0x01, 0xB3) +
            bytes(
                0x02,
                0x0B, 0x05
            ) + text("text/plain") + "Hello".toByteArray(Charsets.UTF_8) +
            bytes(
                0x0B, 0x03
            ) + text("image/jpeg") + bytes(0xFF, 0xD8, 0xFF)

        val message = MmsPdu.parseMessage(pdu)

        assertNotNull(message)
        message!!
        assertEquals(MmsPdu.TYPE_RETRIEVE_CONF, message.type)
        assertEquals("fixture-42", message.messageId)
        assertEquals(0x654F1A80L, message.dateSeconds)
        assertEquals("+15551234567", message.from)
        assertEquals("Independent fixture", message.subject)
        assertEquals(2, message.parts.size)
        assertEquals("Hello", message.bodyText())
        assertEquals("image/jpeg", message.parts[1].contentType)
        assertArrayEquals(bytes(0xFF, 0xD8, 0xFF), message.parts[1].data)
    }

    @Test
    fun parseMessage_selectsRelatedRootFromIndependentFixtureWhenImageComesFirst() {
        val relatedType = bytes(0xB3, 0x8A) + text("<root>")

        val imageHeaders = text("image/png") + bytes(0xC0) + text("<image>")
        val imageData = bytes(0xFF, 0xD8, 0xFF)
        val imagePart = bytes(imageHeaders.size, imageData.size) +
            imageHeaders + imageData

        val textHeaders = text("text/plain") + bytes(0xC0) + text("<root>")
        val textData = "Root body".toByteArray(Charsets.UTF_8)
        val textPart = bytes(textHeaders.size, textData.size) +
            textHeaders + textData

        val pdu = bytes(
            0x8C, 0x84,
            0x8D, 0x92,
            0x84, relatedType.size
        ) + relatedType +
            bytes(0x02) + imagePart + textPart

        val message = MmsPdu.parseMessage(pdu)

        assertNotNull(message)
        message!!
        assertEquals(2, message.parts.size)
        assertEquals("image/png", message.parts[0].contentType)
        assertEquals("text/plain", message.parts[1].contentType)
        assertEquals("<root>", message.presentationPart?.contentId)
        assertEquals("Root body", message.bodyText())
        assertArrayEquals(imageData, message.parts[0].data)
    }

    @Test
    fun `тело одной частью — тоже читается`() {
        val pdu = bytes(0x8C, 0x84, 0x8D, 0x92, 0x84, 0x83) + "plain".toByteArray()
        val m = MmsPdu.parseMessage(pdu)!!
        assertEquals(1, m.parts.size)
        assertEquals("plain", m.bodyText())
    }

    @Test
    fun `получено — тип, транзакция, статус`() {
        val pdu = MmsPdu.composeNotifyResp("T42")
        val m = MmsPdu.parseMessage(pdu)!!
        assertEquals(MmsPdu.TYPE_NOTIFYRESP_IND, m.type)
        assertEquals("T42", m.transactionId)
        assertEquals(MmsPdu.STATUS_RETRIEVED, m.status)
    }

    @Test
    fun `ответ на отправку — статус и номер сообщения`() {
        val conf = bytes(0x8C, 0x81) + bytes(0x98) + text("tx-1") + bytes(0x8D, 0x92) +
            bytes(0x92, 0x80) + bytes(0x8B) + text("mid-77")
        val m = MmsPdu.parseMessage(conf)!!
        assertEquals(MmsPdu.TYPE_SEND_CONF, m.type)
        assertEquals(MmsPdu.RESPONSE_OK, m.responseStatus)
        assertEquals("mid-77", m.messageId)
    }

    @Test
    fun `тема в кодировке windows-1251 и длинные числа`() {
        val cp = "Отчёт".toByteArray(charset("windows-1251"))
        // Encoded-string-value: длина, charset 2251 как Long-integer (2 байта), строка
        val enc = bytes(0x02, 0x08, 0xCB) + cp + byteArrayOf(0)
        val pdu = bytes(0x8C, 0x84, 0x96, enc.size) + enc
        assertEquals("Отчёт", MmsPdu.parseMessage(pdu)!!.subject)
    }

    @Test
    fun `адреса — без TYPE=PLMN и в виде протокола`() {
        assertEquals("+79001234567", MmsPdu.cleanAddress("+79001234567/TYPE=PLMN"))
        assertEquals("+79001234567/TYPE=PLMN", MmsPdu.addressOf("+7 (900) 123-45-67"))
        assertEquals("user@example.org", MmsPdu.addressOf("user@example.org"))
    }

    @Test
    fun `большие части — длины uintvar в несколько байт`() {
        val big = ByteArray(70_000) { (it % 251).toByte() }
        val pdu = MmsPdu.composeSendReq(listOf("+79001234567"), "", listOf(MmsPdu.Part("image/png", big)), "tx-3")
        val m = MmsPdu.parseMessage(pdu)!!
        assertArrayEquals(big, m.parts.first { it.isImage }.data)
        assertEquals("", m.bodyText())
    }
    private fun multipartPartWithId(
        contentType: String,
        contentId: String,
        payload: ByteArray
    ): ByteArray {
        val headers = text(contentType) + bytes(0xC0) + text(contentId)
        return bytes(headers.size, payload.size) + headers + payload
    }

    private fun relatedPdu(
        start: String?,
        type: String?,
        vararg parts: ByteArray
    ): ByteArray {
        val contentType = java.io.ByteArrayOutputStream()
        contentType.write(0xB3) // application/vnd.wap.multipart.related
        type?.let {
            contentType.write(0x89) // type parameter
            contentType.write(text(it))
        }
        start?.let {
            contentType.write(0x8A) // start parameter
            contentType.write(text(it))
        }
        val ct = contentType.toByteArray()
        return bytes(0x8C, 0x84, 0x8D, 0x92, 0x84, ct.size) +
            ct + multipartBody(*parts)
    }

    @Test
    fun parseMessage_selectsPresentationPartByStartContentId() {
        val message = MmsPdu.parseMessage(
            relatedPdu(
                start = "<root>",
                type = "image/png",
                multipartPartWithId("text/plain", "<other>", "Other text".toByteArray()),
                multipartPartWithId("text/plain", "<root>", "Root text".toByteArray()),
                multipartPartWithId("image/png", "<image>", bytes(1, 2, 3))
            )
        )

        assertNotNull(message)
        message!!
        assertEquals(3, message.parts.size)
        assertEquals("<root>", message.presentationPart?.contentId)
        assertEquals("Root text", message.bodyText())
        assertTrue(message.parts.any { it.isImage })
    }

    @Test
    fun parseMessage_selectsPresentationPartByTypeWhenStartIsMissing() {
        val message = MmsPdu.parseMessage(
            relatedPdu(
                start = null,
                type = "image/png",
                multipartPartWithId("text/plain", "<text>", "Body text".toByteArray()),
                multipartPartWithId("image/png", "<root-image>", bytes(4, 5, 6))
            )
        )

        assertNotNull(message)
        message!!
        assertEquals("<root-image>", message.presentationPart?.contentId)
        assertEquals(2, message.parts.size)
        assertEquals("Body text", message.bodyText())
    }

    private fun multipartWithTransferEncoding(
        encoding: String,
        payload: ByteArray
    ): ByteArray {
        val partHeaders = text("text/plain") +
            bytes(0xC8) +
            text(encoding)

        return bytes(0x8C, 0x80, 0x84, 0xB3) +
            bytes(1, partHeaders.size, payload.size) +
            partHeaders +
            payload
    }


    private fun multipartPart(contentType: String, payload: ByteArray): ByteArray {
        val headers = text(contentType)
        return bytes(headers.size, payload.size) + headers + payload
    }

    private fun multipartBody(vararg parts: ByteArray): ByteArray {
        return bytes(parts.size) + parts.fold(ByteArray(0)) { result, part ->
            result + part
        }
    }

    private fun dispositionPart(
        dispositionToken: Int,
        dispositionFilename: String?,
        payload: ByteArray,
        contentTypeName: String? = null
    ): ByteArray {
        val contentTypeText = text("image/jpeg")
        val contentType = if (contentTypeName == null) {
            contentTypeText
        } else {
            val parameter = bytes(0x97) + text(contentTypeName)
            bytes(contentTypeText.size + parameter.size) +
                contentTypeText + parameter
        }

        val dispositionValue = bytes(dispositionToken) +
            (dispositionFilename?.let { bytes(0x98) + text(it) } ?: ByteArray(0))
        val dispositionHeader = bytes(0xAE, dispositionValue.size) + dispositionValue
        val headers = contentType + dispositionHeader

        return bytes(headers.size, payload.size) + headers + payload
    }

    private fun dispositionPdu(part: ByteArray): ByteArray =
        bytes(0x8C, 0x80, 0x84, 0xB3) + multipartBody(part)

    private fun nestedMultipartPdu(nestedBody: ByteArray): ByteArray {
        val nestedHeaders = text("multipart/alternative")
        val outerBody = bytes(nestedHeaders.size, nestedBody.size) +
            nestedHeaders + nestedBody

        return bytes(0x8C, 0x80, 0x84, 0xB3) +
            bytes(1) + outerBody
    }

    @Test
    fun parseMessage_enforcesMultipartNestingDepthLimit() {
        fun uintvar(input: Int): ByteArray {
            var value = input
            val result = ArrayList<Byte>()
            result.add((value and 0x7F).toByte())
            value = value ushr 7

            while (value > 0) {
                result.add(0, ((value and 0x7F) or 0x80).toByte())
                value = value ushr 7
            }

            return result.toByteArray()
        }

        fun part(contentType: String, payload: ByteArray): ByteArray {
            val headers = text(contentType)
            return uintvar(headers.size) + uintvar(payload.size) +
                headers + payload
        }

        fun nestedBody(depth: Int): ByteArray {
            var body = multipartBody(part("text/plain", bytes(0x78)))

            repeat(depth) {
                body = multipartBody(
                    part("multipart/alternative", body)
                )
            }

            return body
        }

        fun pdu(body: ByteArray): ByteArray {
            val outerPart = part("multipart/alternative", body)
            return bytes(0x8C, 0x80, 0x84, 0xB3) +
                bytes(1) + outerPart
        }

        assertNotNull(MmsPdu.parseMessage(pdu(nestedBody(6))))
        assertNull(MmsPdu.parseMessage(pdu(nestedBody(7))))
    }

    @Test
    fun parseMessage_rejectsMalformedNestedMultipartData() {
        val nestedHeaders = text("multipart/alternative")
        val malformedNestedBody = bytes(1, 20, 1) + text("text/plain")
        val outerPart = bytes(nestedHeaders.size, malformedNestedBody.size) +
            nestedHeaders + malformedNestedBody

        val pdu = bytes(0x8C, 0x80, 0x84, 0xB3) +
            bytes(1) + outerPart

        assertNull(MmsPdu.parseMessage(pdu))
    }

    @Test
    fun parseMessage_rejectsMoreThan64PartsAcrossNestedMultiparts() {
        val nestedHeaders = text("multipart/alternative")
        val leaf1 = multipartPart("text/plain", bytes(0x78))
        val leaf2 = multipartPart("text/plain", bytes(0x79))
        val nestedBody = multipartBody(leaf1, leaf2)
        val outerPart = bytes(nestedHeaders.size, nestedBody.size) +
            nestedHeaders + nestedBody

        val pdu = bytes(0x8C, 0x80, 0x84, 0xB3, 33) +
            (0 until 33).fold(ByteArray(0)) { acc, _ -> acc + outerPart }

        assertNull(MmsPdu.parseMessage(pdu))
    }    

    @Test
    fun parseMessage_rejectsMoreThan64MultipartParts() {
        val headers = text("text/plain")
        val part = bytes(headers.size, 1) + headers + bytes(0x78)
        val pdu = bytes(0x8C, 0x80, 0x84, 0xB3, 65) +
            (0 until 65).fold(ByteArray(0)) { acc, _ -> acc + part }

        assertNull(MmsPdu.parseMessage(pdu))
    }

    @Test
    fun parseMessage_rejectsTruncatedMultipartPartHeaders() {
        val pdu = bytes(0x8C, 0x80, 0x84, 0xB3) +
            bytes(1, 20, 2) +
            text("image/jpeg")

        assertNull(MmsPdu.parseMessage(pdu))
    }

    @Test
    fun parseMessage_rejectsTruncatedMultipartPartData() {
        val headers = text("image/jpeg")
        val pdu = bytes(0x8C, 0x80, 0x84, 0xB3) +
            bytes(1, headers.size, 10) +
            headers + bytes(0xFF, 0xD8)

        assertNull(MmsPdu.parseMessage(pdu))
    }

    @Test
    fun parseMessage_flattensNestedMultipartParts() {
        val nested = multipartBody(
            multipartPart("image/png", bytes(1, 2, 3)),
            multipartPart("text/plain", "Nested message".toByteArray(Charsets.UTF_8))
        )

        val message = MmsPdu.parseMessage(nestedMultipartPdu(nested))

        assertNotNull(message)
        assertEquals(2, message!!.parts.size)
        assertTrue(message.parts[0].isImage)
        assertTrue(message.parts[1].isText)
        assertEquals("Nested message", message.bodyText())
        assertArrayEquals(bytes(1, 2, 3), message.parts[0].data)
    }

    @Test
    fun parseMessage_keepsTextAfterImageInNestedMultipart() {
        val nested = multipartBody(
            multipartPart("image/png", bytes(4, 5, 6)),
            multipartPart("text/plain", "Text after image".toByteArray(Charsets.UTF_8))
        )

        val message = MmsPdu.parseMessage(nestedMultipartPdu(nested))

        assertNotNull(message)
        assertEquals("Text after image", message!!.bodyText())
        assertEquals(2, message.parts.size)
    }

    @Test
    fun parseMessage_decodesWindows1251TextPart() {
        val encodedText = "Привет".toByteArray(charset("windows-1251"))
        val contentType = bytes(0x05, 0x83, 0x81, 0x02, 0x08, 0xCB)
        val partHeaders = contentType
        val part = bytes(partHeaders.size, encodedText.size) +
            partHeaders + encodedText
        val pdu = bytes(0x8C, 0x84, 0x8D, 0x92, 0x84, 0xB3) +
            bytes(1) + part

        val message = MmsPdu.parseMessage(pdu)

        assertNotNull(message)
        assertEquals(2251, message!!.parts.single().charset)
        assertEquals("Привет", message.bodyText())
    }

    @Test
    fun parseMessage_decodesBase64TransferEncoding() {
        val pdu = multipartWithTransferEncoding(
            "base64",
            "SGVsbG8=".toByteArray(Charsets.US_ASCII)
        )

        val message = MmsPdu.parseMessage(pdu)

        assertNotNull(message)
        assertEquals(1, message!!.parts.size)
        assertArrayEquals(
            "Hello".toByteArray(Charsets.UTF_8),
            message.parts.single().data
        )
    }

    @Test
    fun parseMessage_decodesQuotedPrintableTransferEncoding() {
        val pdu = multipartWithTransferEncoding(
            "quoted-printable",
            "Hello=20world=21".toByteArray(Charsets.US_ASCII)
        )

        val message = MmsPdu.parseMessage(pdu)

        assertNotNull(message)
        assertEquals(1, message!!.parts.size)
        assertArrayEquals(
            "Hello world!".toByteArray(Charsets.UTF_8),
            message.parts.single().data
        )
    }

    @Test
    fun parseMessage_readsAttachmentDispositionAndFilename() {
        val message = MmsPdu.parseMessage(
            dispositionPdu(dispositionPart(0x81, "photo.jpg", bytes(1, 2, 3)))
        )

        assertNotNull(message)
        val part = message!!.parts.single()
        assertEquals("attachment", part.disposition)
        assertEquals("photo.jpg", part.filename)
    }

    @Test
    fun parseMessage_readsInlineDisposition() {
        val message = MmsPdu.parseMessage(
            dispositionPdu(dispositionPart(0x82, null, bytes(4, 5, 6)))
        )

        assertNotNull(message)
        val part = message!!.parts.single()
        assertEquals("inline", part.disposition)
        assertNull(part.filename)
    }

    @Test
    fun parseMessage_usesContentTypeNameWhenDispositionFilenameIsMissing() {
        val message = MmsPdu.parseMessage(
            dispositionPdu(
                dispositionPart(0x81, null, bytes(7, 8, 9), "fallback.jpg")
            )
        )

        assertNotNull(message)
        assertEquals("fallback.jpg", message!!.parts.single().filename)
    }

    @Test
    fun parseMessage_prefersContentTypeNameOverDispositionFilename() {
        val message = MmsPdu.parseMessage(
            dispositionPdu(
                dispositionPart(0x81, "disposition.jpg", bytes(10, 11), "content-type.jpg")
            )
        )

        assertNotNull(message)
        assertEquals("content-type.jpg", message!!.parts.single().filename)
    }

    @Test
    fun parseMessage_preservesBccRecipient() {
        val pdu = bytes(0x8C, 0x84, 0x81) +
            text("+79001112233/TYPE=PLMN") +
            bytes(0x8D, 0x92, 0x84, 0x83) +
            "plain".toByteArray()

        val message = MmsPdu.parseMessage(pdu)!!

        assertEquals(listOf("+79001112233"), message.bcc)
        assertEquals("plain", message.bodyText())
    }
}
