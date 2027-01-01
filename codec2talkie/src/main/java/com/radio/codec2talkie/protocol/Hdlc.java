package com.radio.codec2talkie.protocol;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.radio.codec2talkie.protocol.message.TextMessage;
import com.radio.codec2talkie.protocol.position.Position;
import com.radio.codec2talkie.settings.PreferenceKeys;
import com.radio.codec2talkie.settings.SettingsWrapper;
import com.radio.codec2talkie.tools.BitTools;
import com.radio.codec2talkie.tools.ChecksumTools;
import com.radio.codec2talkie.transport.MultiStreamBitTransport;
import com.radio.codec2talkie.transport.Transport;

import java.io.IOException;
import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class Hdlc implements Protocol {
    private static final String TAG = Hdlc.class.getSimpleName();

    private static final int RX_BUFFER_SIZE = 8192;

    protected Transport _transport;
    private ProtocolCallback _parentProtocolCallback;

    protected final byte[] _rxDataBuffer;

    private final int _prefixSymCount;
    private FrameDecoder[] _frameDecoders;
    private byte[][] _rxStreamBuffers;
    private byte[][] _rxStreamConfidence;
    private int[] _rxStreamBitCounts;
    private MultiStreamBitTransport _multiStreamTransport;
    private final byte[][] _recentFrames = new byte[16][];
    private final long[] _recentFrameTimes = new long[_recentFrames.length];
    private int _recentFrameIndex;

    public Hdlc(SharedPreferences sharedPreferences) {
        double preambleLenSec = Integer.parseInt(sharedPreferences.getString(PreferenceKeys.PORTS_SOUND_MODEM_PREAMBLE, "200")) / 1000.0;
        int modemSpeed = SettingsWrapper.getFskSpeed(sharedPreferences);
        _prefixSymCount = (int) (preambleLenSec * modemSpeed / 8);

        _rxDataBuffer = new byte[RX_BUFFER_SIZE];
    }

    @Override
    public void initialize(Transport transport, Context context, ProtocolCallback protocolCallback) throws IOException {
        _transport = transport;
        _parentProtocolCallback = protocolCallback;
        if (transport instanceof MultiStreamBitTransport) {
            _multiStreamTransport = (MultiStreamBitTransport) transport;
            int streamCount = _multiStreamTransport.bitStreamCount();
            _frameDecoders = new FrameDecoder[streamCount];
            _rxStreamBuffers = new byte[streamCount][RX_BUFFER_SIZE];
            _rxStreamConfidence = new byte[streamCount][RX_BUFFER_SIZE];
            _rxStreamBitCounts = new int[streamCount];
        } else {
            _frameDecoders = new FrameDecoder[1];
        }
        for (int i = 0; i < _frameDecoders.length; i++) {
            _frameDecoders[i] = new FrameDecoder();
        }
    }

    @Override
    public int getPcmAudioRecordBufferSize() {
        Log.w(TAG, "getPcmAudioBufferSize() is not supported");
        return -1;
    }

    @Override
    public void sendPcmAudio(String src, String dst, short[] pcmFrame) throws IOException {
        Log.w(TAG, "sendPcmAudio() is not supported");
    }

    @Override
    public void sendCompressedAudio(String src, String dst, byte[] frame) throws IOException {
        _transport.write(hdlcEncode(frame));
    }

    @Override
    public void sendTextMessage(TextMessage textMessage) throws IOException {
        Log.w(TAG, "sendTextMessage() is not supported");
    }

    @Override
    public void sendData(String src, String dst, String path, byte[] dataPacket) throws IOException {
        _transport.write(hdlcEncode(dataPacket));
    }

    @Override
    public boolean receive() throws IOException {
        if (_multiStreamTransport != null) {
            int samplesRead = _multiStreamTransport.readBitStreams(
                    _rxStreamBuffers, _rxStreamConfidence, _rxStreamBitCounts);
            if (samplesRead > 0) {
                List<DecodedFrame> frames = new ArrayList<>();
                for (int stream = 0; stream < _rxStreamBuffers.length; stream++) {
                    for (int i = 0; i < _rxStreamBitCounts[stream]; i++) {
                        DecodedFrame frame = _frameDecoders[stream].consume(
                                _rxStreamBuffers[stream][i], _rxStreamConfidence[stream][i]);
                        if (frame != null) {
                            addBestFrame(frames, frame);
                        }
                    }
                }
                for (DecodedFrame frame : frames) {
                    if (!isRecentDuplicate(frame._payload)) {
                        _parentProtocolCallback.onReceiveCompressedAudio(null, null, frame._payload);
                    }
                }
            }
            return false;
        }

        int bitsRead = _transport.read(_rxDataBuffer);
        if (bitsRead > 0) {
            for (int i = 0; i < bitsRead; i++) {
                DecodedFrame frame = _frameDecoders[0].consume(_rxDataBuffer[i], (byte) 0xff);
                if (frame != null) {
                    _parentProtocolCallback.onReceiveCompressedAudio(null, null, frame._payload);
                }
            }
        }
        return false;
    }

    private static void addBestFrame(List<DecodedFrame> frames, DecodedFrame candidate) {
        for (int i = 0; i < frames.size(); i++) {
            DecodedFrame existing = frames.get(i);
            if (Arrays.equals(existing._payload, candidate._payload)) {
                if (candidate.isBetterThan(existing)) {
                    frames.set(i, candidate);
                }
                return;
            }
        }
        frames.add(candidate);
    }

    private static DecodedFrame decodePacket(byte[] packetBits, byte[] confidenceBits) {
        byte[] packetBytes = new byte[(packetBits.length + 7) / 8];
        byte[] packetByteConfidence = new byte[packetBits.length];
        int byteCount = 0;
        int bitInByte = 0;
        int currentByte = 0;
        int consecutiveOnes = 0;
        int confidenceTotal = 0;
        int confidenceCount = 0;
        boolean skipStuffedBit = false;

        for (int i = 0; i < packetBits.length; i++) {
            int bit = packetBits[i] & 1;
            if (skipStuffedBit) {
                if (bit != 0) return null;
                skipStuffedBit = false;
                continue;
            }

            currentByte >>>= 1;
            if (bit == 1) {
                currentByte |= 0x80;
                consecutiveOnes++;
            } else {
                consecutiveOnes = 0;
            }

            int confidence = confidenceBits[i] & 0xff;
            packetByteConfidence[byteCount * 8 + bitInByte] = (byte) confidence;
            confidenceTotal += confidence;
            confidenceCount++;
            bitInByte++;

            if (bitInByte == 8) {
                packetBytes[byteCount++] = (byte) currentByte;
                currentByte = 0;
                bitInByte = 0;
            }

            if (consecutiveOnes == 5) {
                skipStuffedBit = true;
                consecutiveOnes = 0;
            }
        }

        if (bitInByte != 0 || byteCount <= 2) return null;

        if (hasValidFcs(packetBytes, byteCount)) {
            return new DecodedFrame(
                    Arrays.copyOf(packetBytes, byteCount - 2),
                    0,
                    confidenceCount == 0 ? 0 : confidenceTotal / confidenceCount);
        }

        return trySingleAndBurstCorrections(
                packetBytes, byteCount, packetByteConfidence, confidenceTotal, confidenceCount);
    }

    private static DecodedFrame trySingleAndBurstCorrections(
            byte[] packetBytes,
            int packetLength,
            byte[] confidence,
            int confidenceTotal,
            int confidenceCount) {
        final int maxWeakBits = 24;
        final int maxSeparatedBits = 12;
        final int maxRepairConfidence = 96;
        int[] weakBitPositions = new int[maxWeakBits];
        int[] weakBitConfidence = new int[maxWeakBits];
        int weakCount = 0;

        for (int bit = 0; bit < packetLength * 8; bit++) {
            int quality = confidence[bit] & 0xff;
            if (quality > maxRepairConfidence) continue;
            if (weakCount == maxWeakBits && quality >= weakBitConfidence[maxWeakBits - 1]) continue;

            int position = weakCount < maxWeakBits ? weakCount : maxWeakBits - 1;
            while (position > 0 && weakBitConfidence[position - 1] > quality) {
                weakBitPositions[position] = weakBitPositions[position - 1];
                weakBitConfidence[position] = weakBitConfidence[position - 1];
                position--;
            }
            if (position < maxWeakBits) {
                weakBitPositions[position] = bit;
                weakBitConfidence[position] = quality;
                weakCount = Math.min(maxWeakBits, weakCount + 1);
            }
        }

        for (int i = 0; i < weakCount; i++) {
            int bit = weakBitPositions[i];
            flipBit(packetBytes, bit);
            if (hasValidFcs(packetBytes, packetLength)) {
                return makeCorrectedFrame(packetBytes, packetLength, 1, confidenceTotal, confidenceCount);
            }
            flipBit(packetBytes, bit);
        }

        for (int i = 0; i < weakCount; i++) {
            int firstBit = weakBitPositions[i];
            for (int burstLength = 2; burstLength <= 3; burstLength++) {
                boolean weakBurst = firstBit + burstLength <= packetLength * 8;
                for (int j = 0; weakBurst && j < burstLength; j++) {
                    weakBurst = (confidence[firstBit + j] & 0xff) <= maxRepairConfidence;
                }
                if (!weakBurst) continue;

                for (int j = 0; j < burstLength; j++) flipBit(packetBytes, firstBit + j);
                if (hasValidFcs(packetBytes, packetLength)) {
                    return makeCorrectedFrame(
                            packetBytes, packetLength, burstLength, confidenceTotal, confidenceCount);
                }
                for (int j = 0; j < burstLength; j++) flipBit(packetBytes, firstBit + j);
            }
        }

        for (int i = 0; i < Math.min(weakCount, maxSeparatedBits); i++) {
            int firstBit = weakBitPositions[i];
            for (int j = i + 1; j < Math.min(weakCount, maxSeparatedBits); j++) {
                int secondBit = weakBitPositions[j];
                if (Math.abs(firstBit - secondBit) <= 1) continue;
                flipBit(packetBytes, firstBit);
                flipBit(packetBytes, secondBit);
                if (hasValidFcs(packetBytes, packetLength)) {
                    return makeCorrectedFrame(packetBytes, packetLength, 2, confidenceTotal, confidenceCount);
                }
                flipBit(packetBytes, secondBit);
                flipBit(packetBytes, firstBit);
            }
        }
        return null;
    }

    private static DecodedFrame makeCorrectedFrame(
            byte[] packetBytes, int packetLength, int correctedBits, int confidenceTotal, int confidenceCount) {
        return new DecodedFrame(
                Arrays.copyOf(packetBytes, packetLength - 2),
                correctedBits,
                confidenceCount == 0 ? 0 : confidenceTotal / confidenceCount);
    }

    private static void flipBit(byte[] bytes, int bitIndex) {
        bytes[bitIndex / 8] ^= (byte) (1 << (bitIndex % 8));
    }

    private static boolean hasValidFcs(byte[] packetBytes, int packetLength) {
        int contentLength = packetLength - 2;
        int calculatedCrc = ChecksumTools.calculateFcs(packetBytes, 0, contentLength);
        int packetCrc = ((int) packetBytes[contentLength] & 0xff)
                | (((int) packetBytes[contentLength + 1] & 0xff) << 8);
        return calculatedCrc == packetCrc;
    }

    private boolean isRecentDuplicate(byte[] packet) {
        long now = System.currentTimeMillis();
        for (int i = 0; i < _recentFrames.length; i++) {
            if (_recentFrames[i] != null
                    && now - _recentFrameTimes[i] < 500
                    && Arrays.equals(_recentFrames[i], packet)) {
                return true;
            }
        }
        _recentFrames[_recentFrameIndex] = Arrays.copyOf(packet, packet.length);
        _recentFrameTimes[_recentFrameIndex] = now;
        _recentFrameIndex = (_recentFrameIndex + 1) % _recentFrames.length;
        return false;
    }

    private static final class FrameDecoder {
        private final ByteBuffer _frameBuffer = ByteBuffer.allocate(RX_BUFFER_SIZE);
        private final byte[] _confidenceBuffer = new byte[RX_BUFFER_SIZE];
        private int _readByte;

        private DecodedFrame consume(byte bit, byte confidence) {
            _readByte = ((_readByte << 1) | bit) & 0xff;
            if (_readByte != 0x7e) {
                if (_frameBuffer.position() >= _confidenceBuffer.length) {
                    Log.e(TAG, "HDLC frame buffer overflow; resetting decoder");
                    _frameBuffer.clear();
                    _readByte = 0;
                    return null;
                }
                try {
                    _confidenceBuffer[_frameBuffer.position()] = confidence;
                    _frameBuffer.put(bit);
                } catch (BufferOverflowException e) {
                    Log.e(TAG, "HDLC frame buffer overflow; resetting decoder");
                    _frameBuffer.clear();
                }
                return null;
            }

            int position = _frameBuffer.position();
            _frameBuffer.position(position >= 7 ? position - 7 : 0);
            _frameBuffer.flip();
            byte[] packetBits = new byte[_frameBuffer.remaining()];
            _frameBuffer.get(packetBits);
            byte[] packetConfidence = Arrays.copyOf(_confidenceBuffer, packetBits.length);
            _frameBuffer.clear();
            _readByte = 0;

            return decodePacket(packetBits, packetConfidence);
        }
    }

    private static final class DecodedFrame {
        private final byte[] _payload;
        private final int _correctedBits;
        private final int _confidence;

        private DecodedFrame(byte[] payload, int correctedBits, int confidence) {
            _payload = payload;
            _correctedBits = correctedBits;
            _confidence = confidence;
        }

        private boolean isBetterThan(DecodedFrame other) {
            return _correctedBits < other._correctedBits
                    || (_correctedBits == other._correctedBits && _confidence > other._confidence);
        }
    }

    @Override
    public void sendPosition(Position position) {
        Log.w(TAG, "sendPosition() is not supported");
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
    }

    public byte[] genPreamble(int count) {
        byte[] preamble = new byte[count];
        Arrays.fill(preamble, (byte) 0x7e);
        return BitTools.convertToHDLCBitArray(preamble, false);
    }

    public byte[] hdlcEncode(byte[] dataSrc) {
        ByteBuffer buffer = ByteBuffer.allocate(dataSrc.length + 2);

        // include checksum
        buffer.put(dataSrc);
        int fcs = ChecksumTools.calculateFcs(dataSrc);
        // least significant byte first
        buffer.put((byte)(fcs & 0xff));
        buffer.put((byte)((fcs >> 8) & 0xff));

        // convert to bits
        buffer.flip();
        byte[] data = new byte[buffer.remaining()];
        buffer.get(data);
        //Log.i(TAG, "TX: " + DebugTools.bytesToHex(data));

        byte[] dataBytesAsBits = BitTools.convertToHDLCBitArray(data, true);

        // add preamble
        ByteBuffer hdlcBitBuffer = ByteBuffer.allocate(dataBytesAsBits.length + 8*_prefixSymCount + 8*10);
        hdlcBitBuffer.put(genPreamble(_prefixSymCount));
        hdlcBitBuffer.put(dataBytesAsBits);
        hdlcBitBuffer.put(genPreamble(2));

        // return
        hdlcBitBuffer.flip();
        byte[] r = new byte[hdlcBitBuffer.remaining()];
        hdlcBitBuffer.get(r);
        return r;
    }
}
