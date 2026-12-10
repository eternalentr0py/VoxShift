package dev.voxshift.core.wire;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * VoxShift wire protocol v1 (see docs/PROTOCOL.md).
 *
 * All header fields are big-endian. Audio payloads are signed 16-bit little-endian PCM,
 * interleaved when there is more than one channel.
 *
 * Connection flow:
 *   client -> Hello
 *   server -> Reply (status)
 *   then, repeatedly:
 *     client -> Frame(AUDIO, seq, pcm)         server -> Frame(AUDIO, seq, pcm of the SAME length)
 *     client -> Frame(CONTROL, seq, "k=v\n..") (no reply)
 *   A server that is shutting down answers the next AUDIO frame with Frame(BYE) and closes.
 */
public final class Wire {
    private Wire() {}

    public static final int MAGIC = 0x56585331; // "VXS1"
    public static final int TYPE_AUDIO = 1;
    public static final int TYPE_CONTROL = 2;
    /** Server -> client, zero length: the server is shutting down on purpose; stop sending audio. */
    public static final int TYPE_BYE = 3;
    public static final int MAX_PAYLOAD = 1 << 20;
    public static final int MAX_PACKAGE_BYTES = 255;

    public static final int STATUS_OK = 0;
    public static final int STATUS_REFUSED = 1;

    /** First message sent by a client. */
    public static final class Hello {
        public final String pkg;
        public final int sampleRate;
        public final int channels;

        public Hello(String pkg, int sampleRate, int channels) {
            this.pkg = pkg == null ? "" : pkg;
            this.sampleRate = sampleRate;
            this.channels = channels;
        }
    }

    /** One framed message. */
    public static final class Frame {
        public final int type;
        public final int seq;
        public final byte[] payload;

        public Frame(int type, int seq, byte[] payload) {
            this.type = type;
            this.seq = seq;
            this.payload = payload;
        }
    }

    public static void writeHello(DataOutputStream out, Hello h) throws IOException {
        byte[] p = h.pkg.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(p.length, MAX_PACKAGE_BYTES);
        out.writeInt(MAGIC);
        out.writeShort(n);
        out.write(p, 0, n);
        out.writeInt(h.sampleRate);
        out.writeByte(h.channels);
        out.writeByte(0);
        out.flush();
    }

    public static Hello readHello(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) throw new IOException("bad magic");
        int n = in.readUnsignedShort();
        if (n > MAX_PACKAGE_BYTES) throw new IOException("package name too long");
        byte[] p = new byte[n];
        in.readFully(p);
        int rate = in.readInt();
        int ch = in.readUnsignedByte();
        in.readUnsignedByte(); // reserved
        if (rate < 8000 || rate > 192000) throw new IOException("unsupported sample rate " + rate);
        if (ch < 1 || ch > 8) throw new IOException("unsupported channel count " + ch);
        return new Hello(new String(p, StandardCharsets.UTF_8), rate, ch);
    }

    public static void writeReply(DataOutputStream out, int status) throws IOException {
        out.writeInt(MAGIC);
        out.writeByte(status);
        out.writeByte(0);
        out.writeByte(0);
        out.writeByte(0);
        out.flush();
    }

    /** @return the status byte (STATUS_OK on success). */
    public static int readReply(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) throw new IOException("bad magic in reply");
        int status = in.readUnsignedByte();
        in.readUnsignedByte();
        in.readUnsignedByte();
        in.readUnsignedByte();
        return status;
    }

    /** Writes a frame; the caller flushes. */
    public static void writeFrame(DataOutputStream out, int type, int seq,
                                  byte[] payload, int off, int len) throws IOException {
        if (len < 0 || len > MAX_PAYLOAD) throw new IOException("bad payload length " + len);
        out.writeByte(type);
        out.writeInt(seq);
        out.writeInt(len);
        out.write(payload, off, len);
    }

    public static Frame readFrame(DataInputStream in) throws IOException {
        int type = in.readUnsignedByte();
        int seq = in.readInt();
        int len = in.readInt();
        if (len < 0 || len > MAX_PAYLOAD) throw new IOException("bad payload length " + len);
        byte[] payload = new byte[len];
        in.readFully(payload);
        return new Frame(type, seq, payload);
    }
}
