package dev.silian.client;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.timeout.IdleStateHandler;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Pure Netty 4 HTTP/1.1 Bearer-authenticated Upgrade handler and RFC 6455
 * WebSocket frame codec. Uses only Minecraft/NeoForge bundled Netty 4 modules
 * ({@code netty-buffer}, {@code netty-codec}, {@code netty-handler},
 * {@code netty-transport}) with zero external dependencies.
 */
final class WsV2FrameCodec extends ByteToMessageDecoder {
    static final int MAX_HEADER_BYTES = 65_536;
    static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;
    static final int MAX_CONTROL_PAYLOAD = 125;
    static final String WS_PATH = "/v2/ws";
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private static final int OPCODE_CONTINUATION = 0x0;
    private static final int OPCODE_TEXT = 0x1;
    private static final int OPCODE_BINARY = 0x2;
    private static final int OPCODE_CLOSE = 0x8;
    private static final int OPCODE_PING = 0x9;
    private static final int OPCODE_PONG = 0xA;

    private final int maxFrameBytes;
    private boolean fragmentedText;
    private final ByteArrayOutputStream fragmentBuffer = new ByteArrayOutputStream();

    WsV2FrameCodec(int maxFrameBytes) {
        this.maxFrameBytes = maxFrameBytes;
    }

    /** Fired as a Netty user event right after HTTP 101 Switching Protocols. */
    enum HandshakeCompleteEvent {
        INSTANCE
    }

    sealed interface Frame permits TextFrame, PingFrame, PongFrame, CloseFrame {}

    record TextFrame(String text) implements Frame {}

    record PingFrame(byte[] payload) implements Frame {}

    record PongFrame(byte[] payload) implements Frame {}

    record CloseFrame(int statusCode, String reason) implements Frame {}

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (in.readableBytes() < 2) {
            return;
        }
        in.markReaderIndex();
        int b0 = in.readUnsignedByte();
        int b1 = in.readUnsignedByte();

        boolean fin = (b0 & 0x80) != 0;
        int rsv = b0 & 0x70;
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long payloadLen = b1 & 0x7F;

        if (rsv != 0) {
            closeWithProtocolError(ctx, 1002, "unsupported_rsv");
            in.skipBytes(in.readableBytes());
            return;
        }
        if (!masked) {
            closeWithProtocolError(ctx, 1002, "unmasked_client_frame");
            in.skipBytes(in.readableBytes());
            return;
        }
        boolean isControl = (opcode & 0x08) != 0;
        if (isControl && !fin) {
            closeWithProtocolError(ctx, 1002, "fragmented_control_frame");
            in.skipBytes(in.readableBytes());
            return;
        }

        if (payloadLen == 126) {
            if (in.readableBytes() < 2) {
                in.resetReaderIndex();
                return;
            }
            payloadLen = in.readUnsignedShort();
        } else if (payloadLen == 127) {
            if (in.readableBytes() < 8) {
                in.resetReaderIndex();
                return;
            }
            payloadLen = in.readLong();
            if (payloadLen < 0) {
                closeWithProtocolError(ctx, 1002, "invalid_payload_length");
                in.skipBytes(in.readableBytes());
                return;
            }
        }

        if (isControl && payloadLen > MAX_CONTROL_PAYLOAD) {
            closeWithProtocolError(ctx, 1002, "control_frame_too_large");
            in.skipBytes(in.readableBytes());
            return;
        }
        if (payloadLen > maxFrameBytes) {
            closeWithProtocolError(ctx, 1009, "frame_too_large");
            in.skipBytes(in.readableBytes());
            return;
        }

        int needed = 4 + (int) payloadLen;
        if (in.readableBytes() < needed) {
            in.resetReaderIndex();
            return;
        }

        byte[] mask = new byte[4];
        in.readBytes(mask);
        byte[] payload = new byte[(int) payloadLen];
        in.readBytes(payload);
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (payload[i] ^ mask[i & 3]);
        }

        switch (opcode) {
            case OPCODE_PING -> out.add(new PingFrame(payload));
            case OPCODE_PONG -> out.add(new PongFrame(payload));
            case OPCODE_CLOSE -> {
                int code = 1005;
                String reason = "";
                if (payload.length == 1) {
                    closeWithProtocolError(ctx, 1002, "invalid_close_payload");
                    return;
                }
                if (payload.length >= 2) {
                    code = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                    if (payload.length > 2) {
                        try {
                            reason = decodeUtf8Strict(payload, 2, payload.length - 2);
                        } catch (CharacterCodingException exception) {
                            closeWithProtocolError(ctx, 1007, "invalid_utf8");
                            return;
                        }
                    }
                }
                out.add(new CloseFrame(code, reason));
            }
            case OPCODE_TEXT -> {
                if (fragmentedText) {
                    closeWithProtocolError(ctx, 1002, "unexpected_text_during_fragment");
                    return;
                }
                if (fin) {
                    try {
                        out.add(new TextFrame(decodeUtf8Strict(payload, 0, payload.length)));
                    } catch (CharacterCodingException exception) {
                        closeWithProtocolError(ctx, 1007, "invalid_utf8");
                    }
                } else {
                    fragmentBuffer.reset();
                    fragmentBuffer.write(payload, 0, payload.length);
                    fragmentedText = true;
                }
            }
            case OPCODE_CONTINUATION -> {
                if (!fragmentedText) {
                    closeWithProtocolError(ctx, 1002, "unexpected_continuation");
                    return;
                }
                if (fragmentBuffer.size() + payload.length > maxFrameBytes) {
                    fragmentBuffer.reset();
                    fragmentedText = false;
                    closeWithProtocolError(ctx, 1009, "frame_too_large");
                    return;
                }
                fragmentBuffer.write(payload, 0, payload.length);
                if (fin) {
                    byte[] combined = fragmentBuffer.toByteArray();
                    fragmentBuffer.reset();
                    fragmentedText = false;
                    try {
                        out.add(new TextFrame(decodeUtf8Strict(combined, 0, combined.length)));
                    } catch (CharacterCodingException exception) {
                        closeWithProtocolError(ctx, 1007, "invalid_utf8");
                    }
                }
            }
            case OPCODE_BINARY -> closeWithProtocolError(ctx, 1003, "binary_not_supported");
            default -> closeWithProtocolError(ctx, 1002, "unknown_opcode");
        }
    }

    private static void closeWithProtocolError(ChannelHandlerContext ctx, int code, String reason) {
        ctx.writeAndFlush(encodeCloseFrame(code, reason)).addListener(ChannelFutureListener.CLOSE);
    }

    private static String decodeUtf8Strict(byte[] bytes, int offset, int length)
            throws CharacterCodingException {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, length))
                .toString();
    }

    static ByteBuf encodeTextFrame(String text) {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        return encodeFrame(OPCODE_TEXT, payload);
    }

    static ByteBuf encodePingFrame(byte[] payload) {
        byte[] bounded = payload == null ? new byte[0] : payload;
        if (bounded.length > MAX_CONTROL_PAYLOAD) {
            byte[] copy = new byte[MAX_CONTROL_PAYLOAD];
            System.arraycopy(bounded, 0, copy, 0, MAX_CONTROL_PAYLOAD);
            bounded = copy;
        }
        return encodeFrame(OPCODE_PING, bounded);
    }

    static ByteBuf encodePongFrame(byte[] payload) {
        byte[] bounded = payload == null ? new byte[0] : payload;
        if (bounded.length > MAX_CONTROL_PAYLOAD) {
            byte[] copy = new byte[MAX_CONTROL_PAYLOAD];
            System.arraycopy(bounded, 0, copy, 0, MAX_CONTROL_PAYLOAD);
            bounded = copy;
        }
        return encodeFrame(OPCODE_PONG, bounded);
    }

    static ByteBuf encodeCloseFrame(int statusCode, String reason) {
        byte[] reasonBytes = reason == null ? new byte[0] : reason.getBytes(StandardCharsets.UTF_8);
        int reasonLen = Math.min(reasonBytes.length, MAX_CONTROL_PAYLOAD - 2);
        byte[] payload = new byte[2 + reasonLen];
        payload[0] = (byte) ((statusCode >>> 8) & 0xFF);
        payload[1] = (byte) (statusCode & 0xFF);
        if (reasonLen > 0) {
            System.arraycopy(reasonBytes, 0, payload, 2, reasonLen);
        }
        return encodeFrame(OPCODE_CLOSE, payload);
    }

    private static ByteBuf encodeFrame(int opcode, byte[] payload) {
        int len = payload.length;
        int headerSize = len <= 125 ? 2 : (len <= 65_535 ? 4 : 10);
        ByteBuf buf = Unpooled.buffer(headerSize + len);
        buf.writeByte(0x80 | (opcode & 0x0F));
        if (len <= 125) {
            buf.writeByte(len);
        } else if (len <= 65_535) {
            buf.writeByte(126);
            buf.writeShort(len);
        } else {
            buf.writeByte(127);
            buf.writeLong(len);
        }
        buf.writeBytes(payload);
        return buf;
    }

    /**
     * HTTP/1.1 Upgrade handler enforcing exact {@code GET /v2/ws} and
     * constant-time {@code Authorization: Bearer <token>} before completing
     * the RFC 6455 handshake.
     */
    static final class BearerAuthUpgradeHandler extends ByteToMessageDecoder {
        private final byte[] expectedAuthUtf8;
        private final int pingIntervalSeconds;
        private final int maxFrameBytes;
        private final ClientLogger logger;

        BearerAuthUpgradeHandler(
                String token, int pingIntervalSeconds, int maxFrameBytes, ClientLogger logger) {
            this.expectedAuthUtf8 = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
            this.pingIntervalSeconds = pingIntervalSeconds;
            this.maxFrameBytes = maxFrameBytes;
            this.logger = logger;
        }

        @Override
        protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            int readable = in.readableBytes();
            int headerEnd = findHeaderEnd(in);
            if (headerEnd < 0) {
                if (readable > MAX_HEADER_BYTES) {
                    sendHttpErrorAndClose(ctx, 431, "Request Header Fields Too Large", null);
                    in.skipBytes(in.readableBytes());
                }
                return;
            }
            int headerLength = headerEnd - in.readerIndex();
            if (headerLength > MAX_HEADER_BYTES) {
                sendHttpErrorAndClose(ctx, 431, "Request Header Fields Too Large", null);
                in.skipBytes(in.readableBytes());
                return;
            }

            byte[] headerBytes = new byte[headerLength];
            in.readBytes(headerBytes);
            in.skipBytes(4); // consume \r\n\r\n

            String headerText = new String(headerBytes, StandardCharsets.ISO_8859_1);
            String[] lines = headerText.split("\r\n");
            if (lines.length == 0) {
                sendHttpErrorAndClose(ctx, 400, "Bad Request", null);
                return;
            }

            String[] requestLine = lines[0].split(" ");
            if (requestLine.length != 3) {
                sendHttpErrorAndClose(ctx, 400, "Bad Request", null);
                return;
            }
            String method = requestLine[0];
            String target = requestLine[1];
            String version = requestLine[2];
            if (!"HTTP/1.1".equals(version)) {
                sendHttpErrorAndClose(ctx, 400, "Bad Request", null);
                return;
            }

            Map<String, String> headers = new HashMap<>();
            int authCount = 0;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i];
                if (line.isEmpty()) {
                    continue;
                }
                int colon = line.indexOf(':');
                if (colon <= 0) {
                    sendHttpErrorAndClose(ctx, 400, "Bad Request", null);
                    return;
                }
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if ("authorization".equals(name)) {
                    authCount++;
                    headers.put(name, value);
                } else {
                    headers.merge(name, value, (prev, next) -> prev + ", " + next);
                }
            }

            if (!WS_PATH.equals(target)) {
                sendHttpErrorAndClose(ctx, 404, "Not Found", null);
                return;
            }
            if (!"GET".equals(method)) {
                sendHttpErrorAndClose(ctx, 405, "Method Not Allowed", "Allow: GET\r\n");
                return;
            }

            String authorization = headers.get("authorization");
            if (authCount != 1
                    || authorization == null
                    || !MessageDigest.isEqual(
                            expectedAuthUtf8, authorization.getBytes(StandardCharsets.UTF_8))) {
                if (logger != null) {
                    logger.log(
                            "WARN",
                            "ws_handshake",
                            null,
                            "handshake",
                            "401",
                            null,
                            "unauthorized",
                            null);
                }
                sendHttpErrorAndClose(
                        ctx, 401, "Unauthorized", "WWW-Authenticate: Bearer\r\n");
                return;
            }

            String upgrade = headers.get("upgrade");
            String connection = headers.get("connection");
            String wsVersion = headers.get("sec-websocket-version");
            String wsKey = headers.get("sec-websocket-key");
            if (upgrade == null
                    || !containsTokenIgnoreCase(upgrade, "websocket")
                    || connection == null
                    || !containsTokenIgnoreCase(connection, "upgrade")
                    || !"13".equals(wsVersion)
                    || wsKey == null
                    || wsKey.isBlank()) {
                sendHttpErrorAndClose(ctx, 400, "Bad Request", null);
                return;
            }

            String accept = computeAcceptKey(wsKey);
            String response = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: "
                    + accept
                    + "\r\n\r\n";
            ctx.writeAndFlush(Unpooled.copiedBuffer(response, StandardCharsets.US_ASCII));

            if (pingIntervalSeconds > 0) {
                ctx.pipeline()
                        .addAfter(
                                ctx.name(),
                                "ws-idle",
                                new IdleStateHandler(
                                        0, 0, pingIntervalSeconds, TimeUnit.SECONDS));
                ctx.pipeline()
                        .addAfter("ws-idle", "ws-codec", new WsV2FrameCodec(maxFrameBytes));
            } else {
                ctx.pipeline()
                        .addAfter(ctx.name(), "ws-codec", new WsV2FrameCodec(maxFrameBytes));
            }
            ctx.fireUserEventTriggered(HandshakeCompleteEvent.INSTANCE);
            ctx.pipeline().remove(this);
        }

        private static int findHeaderEnd(ByteBuf in) {
            int readerIndex = in.readerIndex();
            int limit = Math.min(in.writerIndex(), readerIndex + MAX_HEADER_BYTES + 4);
            for (int i = readerIndex; i <= limit - 4; i++) {
                if (in.getByte(i) == '\r'
                        && in.getByte(i + 1) == '\n'
                        && in.getByte(i + 2) == '\r'
                        && in.getByte(i + 3) == '\n') {
                    return i;
                }
            }
            return -1;
        }

        private static boolean containsTokenIgnoreCase(String headerValue, String expectedToken) {
            String[] parts = headerValue.split(",");
            for (String part : parts) {
                if (expectedToken.equalsIgnoreCase(part.trim())) {
                    return true;
                }
            }
            return false;
        }

        private static String computeAcceptKey(String key) {
            try {
                MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
                byte[] digest = sha1.digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII));
                return Base64.getEncoder().encodeToString(digest);
            } catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-1 is not available", exception);
            }
        }

        private static void sendHttpErrorAndClose(
                ChannelHandlerContext ctx, int status, String reason, String extraHeaders) {
            StringBuilder builder = new StringBuilder();
            builder.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
            if (extraHeaders != null) {
                builder.append(extraHeaders);
            }
            builder.append("Content-Length: 0\r\n");
            builder.append("Connection: close\r\n\r\n");
            ctx.writeAndFlush(Unpooled.copiedBuffer(builder.toString(), StandardCharsets.US_ASCII))
                    .addListener(ChannelFutureListener.CLOSE);
        }
    }
}
