package com.radio.codec2talkie.transport;

import android.content.Context;
import android.media.AudioTrack;

import com.radio.codec2talkie.modem.FskModem;
import com.radio.codec2talkie.settings.PreferenceKeys;
import com.radio.codec2talkie.tools.BitTools;

import java.io.IOException;
import java.nio.BufferOverflowException;
import java.util.Arrays;

public class SoundModemFsk extends SoundModemBase implements Transport, MultiStreamBitTransport {

    public static final int SAMPLE_RATE = 48000;

    private static final int BIT_BATCH_SIZE = 32;

    private final FskModem _modem;
    private final short[] _recordAudioBuffer;
    private final byte[] _nrziPreviousBits;
    private final byte[] _nrziPreviousConfidence;

    public SoundModemFsk(Context context) {
        super(context, SAMPLE_RATE);

        int bitRate = Integer.parseInt(_sharedPreferences.getString(PreferenceKeys.PORTS_SOUND_MODEM_TYPE, "1200"));
        int gain = Integer.parseInt(_sharedPreferences.getString(PreferenceKeys.PORTS_SOUND_MODEM_GAIN, "10000"));

        _name = "FSK" + bitRate;
        if (_isLoopback) _name += "_";

        int toneFrequency;
        int toneSpacing;
        if (bitRate == 300) {
            toneFrequency = 1600;
            toneSpacing = 200;
        } else if (bitRate == 1200) {
            toneFrequency = 1200;
            toneSpacing = 1000;
        } else {
            throw new IllegalArgumentException("Unsupported FSK bit rate: " + bitRate);
        }

        _modem = new FskModem(SAMPLE_RATE, bitRate, toneFrequency, toneSpacing, gain);
        _recordAudioBuffer = new short[BIT_BATCH_SIZE * _modem.getSamplesPerSymbol()];
        _nrziPreviousBits = new byte[_modem.getDemodStreamCount()];
        _nrziPreviousConfidence = new byte[_modem.getDemodStreamCount()];
        Arrays.fill(_nrziPreviousConfidence, (byte) 0xff);
    }

    @Override
    public String name() {
        return _name;
    }

    @Override
    public int bitStreamCount() {
        return _modem.getDemodStreamCount();
    }

    @Override
    public int readBitStreams(byte[][] data, byte[][] confidence, int[] bitCounts) throws IOException {
        int streamCount = _modem.getDemodStreamCount();
        if (data.length < streamCount || confidence.length < streamCount || bitCounts.length < streamCount) {
            throw new IOException("Not enough output buffers for demodulator streams");
        }

        if (read(_recordAudioBuffer, _recordAudioBuffer.length) == 0) return 0;

        int samplesRead = _modem.demodulateCandidates(_recordAudioBuffer, data, confidence, bitCounts);
        for (int stream = 0; stream < streamCount; stream++) {
            byte previousBit = _nrziPreviousBits[stream];
            byte previousConfidence = _nrziPreviousConfidence[stream];
            for (int i = 0; i < bitCounts[stream]; i++) {
                byte nrziBit = data[stream][i];
                byte nrziConfidence = confidence[stream][i];
                data[stream][i] = previousBit == nrziBit ? (byte) 1 : (byte) 0;
                confidence[stream][i] = (byte) Math.min(
                        previousConfidence & 0xff, nrziConfidence & 0xff);
                previousBit = nrziBit;
                previousConfidence = nrziConfidence;
            }
            _nrziPreviousBits[stream] = previousBit;
            _nrziPreviousConfidence[stream] = previousConfidence;
        }
        return samplesRead;
    }

    @Override
    public int read(byte[] data) throws IOException {
        int streamCount = _modem.getDemodStreamCount();
        byte[][] candidates = new byte[streamCount][BIT_BATCH_SIZE + 4];
        byte[][] confidence = new byte[streamCount][BIT_BATCH_SIZE + 4];
        int[] bitCounts = new int[streamCount];
        if (readBitStreams(candidates, confidence, bitCounts) == 0) return 0;
        int bitsToCopy = Math.min(data.length, bitCounts[0]);
        System.arraycopy(candidates[0], 0, data, 0, bitsToCopy);
        return bitsToCopy;
    }

    @Override
    public int write(byte[] srcDataBytesAsBits) throws IOException {
        pttOn();

        byte[] dataBytesAsBits = BitTools.convertToNRZI(srcDataBytesAsBits);
        short[] audio = _modem.modulate(dataBytesAsBits);

        if (_systemAudioPlayer.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
            _systemAudioPlayer.play();
        }

        if (_isLoopback) {
            synchronized (_recordAudioSampleBuffer) {
                for (short sample : audio) {
                    try {
                        _recordAudioSampleBuffer.put(sample);
                    } catch (BufferOverflowException e) {
                        _recordAudioSampleBuffer.clear();
                    }
                }
            }
        } else {
            _systemAudioPlayer.write(audio, 0, audio.length);
        }
        _systemAudioPlayer.stop();
        pttOff();
        return 0;
    }

    @Override
    public int read(short[] data) throws IOException {
        return 0;
    }

    @Override
    public int write(short[] data) throws IOException {
        return 0;
    }

    @Override
    public void close() throws IOException {
        stop();
    }
}
