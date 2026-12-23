package mj.server.ws

import io.ktor.util.AttributeKey
import io.ktor.websocket.Frame
import io.ktor.websocket.FrameTooBigException
import io.ktor.websocket.WebSocketExtension
import io.ktor.websocket.WebSocketExtensionFactory
import io.ktor.websocket.WebSocketExtensionHeader
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater

internal const val MAX_MESSAGE_BYTES = 64 * 1024

/** 更短的消息一个网络包就能装下，不压缩。停在大厅的连接因此不占压缩窗口。 */
internal const val MIN_COMPRESSED_BYTES = 1024

/** 每条消息压缩后固定以空块结尾，协议规定发送时去掉、接收时补回。 */
private val TAIL = byteArrayOf(0, 0, -1, -1)

/**
 * WebSocket 消息压缩（RFC 7692）。每条 RoomUpdate 都带完整牌桌和整场历史，与上一条几乎相同，
 * 因此下行保留上下文连续压缩。上行要求客户端逐条独立压缩，省去每个连接常驻的解压窗口。
 *
 * 不用 Ktor 自带的实现：它解压不限大小，也不随连接释放 zlib 的本地内存。
 */
internal class MessageCompression private constructor() : WebSocketExtension<Unit>, AutoCloseable {
    private var deflater: Deflater? = null
    private var closed = false

    override val factory get() = MessageCompression
    override val protocols = listOf(WebSocketExtensionHeader(NAME, emptyList()))

    override fun clientNegotiation(negotiatedProtocols: List<WebSocketExtensionHeader>) = false

    /** 其余参数会限制服务端的窗口或上下文，遇到时不启用压缩。 */
    override fun serverNegotiation(requestedProtocols: List<WebSocketExtensionHeader>): List<WebSocketExtensionHeader> {
        val supported = requestedProtocols.any { offer ->
            offer.name == NAME && offer.parseParameters().all { (name) -> name == NO_CLIENT_CONTEXT || name == "client_max_window_bits" }
        }
        // Ktor 会在名称与参数的分号之间多写一个空格，Node 的客户端不接受，所以直接拼进名称。
        return if (supported) listOf(WebSocketExtensionHeader("$NAME; $NO_CLIENT_CONTEXT", emptyList())) else emptyList()
    }

    @Synchronized
    override fun processOutgoingFrame(frame: Frame): Frame {
        if (closed || frame !is Frame.Text || frame.data.size < MIN_COMPRESSED_BYTES) return frame
        val deflater = deflater ?: Deflater(Deflater.DEFAULT_COMPRESSION, true).also { deflater = it }
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, deflater, true).run {
            write(frame.data)
            flush()
        }
        val data = out.toByteArray()
        return Frame.byType(frame.fin, frame.frameType, data.copyOf(data.size - TAIL.size), true, frame.rsv2, frame.rsv3)
    }

    override fun processIncomingFrame(frame: Frame): Frame {
        if (!frame.rsv1) return frame
        return Frame.byType(frame.fin, frame.frameType, inflate(frame.data + TAIL), false, frame.rsv2, frame.rsv3)
    }

    // 校验登录凭据之前就会执行到这里，必须限制解压后的大小。
    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = inflater.inflate(buffer)
                if (count == 0) return out.toByteArray()
                out.write(buffer, 0, count)
                if (out.size() > MAX_MESSAGE_BYTES) throw FrameTooBigException(out.size().toLong())
            }
        } finally {
            inflater.end()
        }
    }

    /** 立即释放压缩窗口（约 256 KB 本地内存），之后仍在排队的消息不再压缩。 */
    @Synchronized
    override fun close() {
        closed = true
        deflater?.end()
        deflater = null
    }

    companion object : WebSocketExtensionFactory<Unit, MessageCompression> {
        private const val NAME = "permessage-deflate"
        private const val NO_CLIENT_CONTEXT = "client_no_context_takeover"

        override val key = AttributeKey<MessageCompression>("MessageCompression")
        override val rsv1 = true
        override val rsv2 = false
        override val rsv3 = false

        override fun install(config: Unit.() -> Unit) = MessageCompression()
    }
}
