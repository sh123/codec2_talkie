package com.radio.codec2talkie.transport;

import java.io.IOException;

public interface MultiStreamBitTransport {
    int bitStreamCount();
    int readBitStreams(byte[][] data, byte[][] confidence, int[] bitCounts) throws IOException;
}
