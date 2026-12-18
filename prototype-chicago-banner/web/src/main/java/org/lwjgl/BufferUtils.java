package org.lwjgl;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Web stand-in for LWJGL's class of the same name. */
public final class BufferUtils {
    public static ByteBuffer createByteBuffer(int n) { return ByteBuffer.wrap(new byte[n]).order(ByteOrder.LITTLE_ENDIAN); }
}
