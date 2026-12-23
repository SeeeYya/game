package mj.server

import io.ktor.websocket.Frame
import io.ktor.websocket.FrameTooBigException
import io.ktor.websocket.FrameType
import io.ktor.websocket.WebSocketExtensionHeader
import io.ktor.websocket.readText
import mj.server.ws.MAX_MESSAGE_BYTES
import mj.server.ws.MIN_COMPRESSED_BYTES
import mj.server.ws.MessageCompression
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MessageCompressionTest {
    private val compression = MessageCompression.install {}
    private val tail = byteArrayOf(0, 0, -1, -1)

    /** 模拟相邻的两条 RoomUpdate：主体相同，只有版本号变化。 */
    private val body = Random(1).nextBytes(3000).joinToString("") { "%02x".format(it) }
    private fun update(version: Int) = Frame.Text("""{"history":"$body","version":$version}""")

    private fun Inflater.message(frame: Frame): String {
        assertTrue(frame.rsv1)
        setInput(frame.data + tail)
        val out = ByteArray(MAX_MESSAGE_BYTES)
        return String(out, 0, inflate(out))
    }

    private fun compressed(data: ByteArray): Frame {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(data)
        val out = ByteArray(data.size + 64)
        val size = deflater.deflate(out, 0, out.size, Deflater.SYNC_FLUSH)
        deflater.end()
        return Frame.byType(true, FrameType.TEXT, out.copyOf(size - tail.size), true, false, false)
    }

    private fun negotiate(vararg offers: String) = compression.serverNegotiation(offers.map {
        val parts = it.split("; ")
        WebSocketExtensionHeader(parts.first(), parts.drop(1))
    }).joinToString { it.toString().trim() }

    @Test
    fun acceptsOnlyOffersItCanHonour() {
        val accepted = "permessage-deflate; client_no_context_takeover"
        assertEquals(accepted, negotiate("permessage-deflate"))
        assertEquals(accepted, negotiate("permessage-deflate; client_max_window_bits"))
        assertEquals(accepted, negotiate("permessage-deflate; client_no_context_takeover; client_max_window_bits=10"))
        assertEquals(accepted, negotiate("permessage-deflate; server_max_window_bits=10", "permessage-deflate"))
        assertEquals("", negotiate())
        assertEquals("", negotiate("x-webkit-deflate-frame"))
        assertEquals("", negotiate("permessage-deflate; server_max_window_bits=10"))
        assertEquals("", negotiate("permessage-deflate; server_no_context_takeover"))
    }

    @Test
    fun laterUpdatesReuseTheContextOfEarlierOnes() {
        val inflater = Inflater(true)
        val sizes = (1..50).map { version ->
            val frame = compression.processOutgoingFrame(update(version))
            assertEquals(update(version).readText(), inflater.message(frame))
            frame.data.size
        }
        assertTrue(sizes.drop(1).all { it < 100 }, sizes.toString())
        inflater.end()
        compression.close()
    }

    @Test
    fun shortMessagesAndMessagesAfterCloseStayPlain() {
        val short = Frame.Text("a".repeat(MIN_COMPRESSED_BYTES - 1))
        assertSame<Frame>(short, compression.processOutgoingFrame(short))
        assertTrue(compression.processOutgoingFrame(update(1)).rsv1)
        compression.close()
        val late = update(2)
        assertSame<Frame>(late, compression.processOutgoingFrame(late))
        compression.close()
    }

    @Test
    fun incomingMessagesAreInflatedIndependentlyWithinTheLimit() {
        val plain = Frame.Text("ping")
        assertSame<Frame>(plain, compression.processIncomingFrame(plain))
        repeat(2) {
            val frame = compression.processIncomingFrame(compressed(update(it).data))
            assertFalse(frame.rsv1)
            assertContentEquals(update(it).data, frame.data)
        }
        val largest = ByteArray(MAX_MESSAGE_BYTES) { 'a'.code.toByte() }
        assertContentEquals(largest, compression.processIncomingFrame(compressed(largest)).data)
        val bomb = compressed(ByteArray(50 * 1024 * 1024))
        assertTrue(bomb.data.size < MAX_MESSAGE_BYTES, "压缩后 ${bomb.data.size} 字节，能通过收包时的大小检查")
        val error = assertFailsWith<FrameTooBigException> { compression.processIncomingFrame(bomb) }
        assertTrue(error.frameSize <= MAX_MESSAGE_BYTES + 4096)
    }
}
