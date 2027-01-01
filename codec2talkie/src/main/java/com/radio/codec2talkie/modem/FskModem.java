package com.radio.codec2talkie.modem;

public final class FskModem {

    private static final int[] FREQUENCY_OFFSETS_HZ = {-100, 0, 100};
    private static final int SLICER_COUNT = 9;
    private static final double MIN_SPACE_GAIN = 0.5;
    private static final double MAX_SPACE_GAIN = 4.0;
    private static final double PLL_LOCKED_INERTIA = 0.74;
    private static final double PLL_SEARCHING_INERTIA = 0.50;
    private static final double PLL_RATE_GAIN = 0.01;

    private final int _sampleRate;
    private final int _bitRate;
    private final int _tone0;
    private final int _tone1;
    private final int _gain;
    private final int _samplesPerSymbol;
    private final double[] _spaceGains;
    private final ReceiverChannel[] _receiverChannels;
    private final SlicerState[] _slicers;
    private final double _inputHighPassPole;
    private final double _inputLowPassAlpha;

    private double _txPhase;
    private double _previousInput;
    private double _highPassOutput;
    private double _lowPassOutput;

    public FskModem(int sampleRate, int bitRate, int tone0, int toneSpacing, int gain) {
        if (sampleRate <= 0 || bitRate <= 0 || sampleRate % bitRate != 0) {
            throw new IllegalArgumentException("Sample rate must be a positive multiple of bit rate");
        }
        if (tone0 <= 0 || toneSpacing <= 0 || gain <= 0 || tone0 + toneSpacing >= sampleRate / 2) {
            throw new IllegalArgumentException("Tone frequencies and gain must be valid and positive");
        }

        _sampleRate = sampleRate;
        _bitRate = bitRate;
        _tone0 = tone0;
        _tone1 = tone0 + toneSpacing;
        _gain = gain;
        _samplesPerSymbol = sampleRate / bitRate;

        double lowCutoff = Math.max(20.0, tone0 - 0.8 * bitRate);
        double highCutoff = Math.min(sampleRate / 2.0 - 1.0, _tone1 + 0.8 * bitRate);
        _inputHighPassPole = Math.exp(-2.0 * Math.PI * lowCutoff / sampleRate);
        _inputLowPassAlpha = 1.0 - Math.exp(-2.0 * Math.PI * highCutoff / sampleRate);

        int filterLength = Math.max(4, _samplesPerSymbol);
        _receiverChannels = new ReceiverChannel[FREQUENCY_OFFSETS_HZ.length];
        for (int i = 0; i < _receiverChannels.length; i++) {
            int offset = FREQUENCY_OFFSETS_HZ[i];
            _receiverChannels[i] = new ReceiverChannel(
                    sampleRate, _tone0 + offset, _tone1 + offset, filterLength);
        }

        _spaceGains = new double[SLICER_COUNT];
        for (int i = 0; i < SLICER_COUNT; i++) {
            double fraction = (double) i / (SLICER_COUNT - 1);
            _spaceGains[i] = MIN_SPACE_GAIN * Math.pow(MAX_SPACE_GAIN / MIN_SPACE_GAIN, fraction);
        }

        _slicers = new SlicerState[getDemodStreamCount()];
        for (int channel = 0; channel < _receiverChannels.length; channel++) {
            for (int slicer = 0; slicer < SLICER_COUNT; slicer++) {
                _slicers[channel * SLICER_COUNT + slicer] =
                        new SlicerState(_bitRate, _sampleRate, _samplesPerSymbol);
            }
        }
    }

    public int getSampleRate() {
        return _sampleRate;
    }

    public int getBitRate() {
        return _bitRate;
    }

    public int getSamplesPerSymbol() {
        return _samplesPerSymbol;
    }

    public int getDemodStreamCount() {
        return FREQUENCY_OFFSETS_HZ.length * SLICER_COUNT;
    }

    public short[] modulate(byte[] bits) {
        short[] output = new short[bits.length * _samplesPerSymbol];
        modulate(output, bits);
        return output;
    }

    public void modulate(short[] output, byte[] bits) {
        if (output.length < bits.length * _samplesPerSymbol) {
            throw new IllegalArgumentException("Output buffer is too small");
        }

        int outputIndex = 0;
        for (byte bit : bits) {
            double frequency = bit == 0 ? _tone0 : _tone1;
            double phaseStep = 2.0 * Math.PI * frequency / _sampleRate;
            for (int i = 0; i < _samplesPerSymbol; i++) {
                _txPhase += phaseStep;
                if (_txPhase >= 2.0 * Math.PI) {
                    _txPhase -= 2.0 * Math.PI;
                }
                int sample = (int) Math.round(2.0 * _gain * Math.cos(_txPhase));
                output[outputIndex++] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample));
            }
        }
    }

    public int demodulateCandidates(
            short[] input,
            byte[][] outputBits,
            byte[][] outputConfidence,
            int[] outputCounts) {
        int streamCount = getDemodStreamCount();
        if (outputBits.length < streamCount
                || outputConfidence.length < streamCount
                || outputCounts.length < streamCount) {
            throw new IllegalArgumentException("Not enough output buffers for demodulator streams");
        }

        int maxBits = (int) Math.ceil(input.length * (double) _bitRate / _sampleRate) + 2;
        for (int stream = 0; stream < streamCount; stream++) {
            if (outputBits[stream].length < maxBits || outputConfidence[stream].length < maxBits) {
                throw new IllegalArgumentException("Demodulator output buffer is too small");
            }
            outputCounts[stream] = 0;
        }

        for (short sample : input) {
            double inputValue = sample;
            _highPassOutput = _inputHighPassPole
                    * (_highPassOutput + inputValue - _previousInput);
            _previousInput = inputValue;
            _lowPassOutput += _inputLowPassAlpha * (_highPassOutput - _lowPassOutput);

            for (int channel = 0; channel < _receiverChannels.length; channel++) {
                ReceiverChannel receiver = _receiverChannels[channel];
                receiver.process(_lowPassOutput);
                for (int slicerIndex = 0; slicerIndex < SLICER_COUNT; slicerIndex++) {
                    int stream = channel * SLICER_COUNT + slicerIndex;
                    double mark = receiver.getMarkAmplitude();
                    double space = receiver.getSpaceAmplitude();
                    double spaceGain = _spaceGains[slicerIndex];
                    double metric = mark - space * spaceGain;
                    double scale = receiver.getDecisionScale(spaceGain);
                    byte confidence = (byte) Math.min(255.0, Math.abs(metric) * 255.0 / scale);

                    SlicerState slicer = _slicers[stream];
                    if (slicer.process(metric)) {
                        int outputIndex = outputCounts[stream]++;
                        if (outputIndex >= outputBits[stream].length) {
                            throw new IllegalArgumentException("Demodulator output buffer is too small");
                        }
                        outputBits[stream][outputIndex] =
                                metric >= 0.0 ? (byte) 0 : (byte) 1;
                        outputConfidence[stream][outputIndex] = confidence;
                    }
                }
            }
        }
        return input.length;
    }

    private static final class ReceiverChannel {
        private final ToneDetector _markDetector;
        private final ToneDetector _spaceDetector;

        private double _markPeak;
        private double _markValley;
        private double _spacePeak;
        private double _spaceValley;

        private ReceiverChannel(int sampleRate, int markFrequency, int spaceFrequency, int filterLength) {
            _markDetector = new ToneDetector(sampleRate, markFrequency, filterLength);
            _spaceDetector = new ToneDetector(sampleRate, spaceFrequency, filterLength);
        }

        private void process(double sample) {
            double mark = _markDetector.process(sample);
            double space = _spaceDetector.process(sample);

            _markPeak = updateEnvelope(mark, _markPeak, true);
            _markValley = updateEnvelope(mark, _markValley, false);
            _spacePeak = updateEnvelope(space, _spacePeak, true);
            _spaceValley = updateEnvelope(space, _spaceValley, false);
        }

        private double getMarkAmplitude() {
            return _markDetector.getAmplitude();
        }

        private double getSpaceAmplitude() {
            return _spaceDetector.getAmplitude();
        }

        private double getDecisionScale(double spaceGain) {
            double scale = 0.5 * ((_markPeak - _markValley)
                    + (_spacePeak - _spaceValley) * spaceGain);
            return scale < 0.0000001 ? 1.0 : scale;
        }

        private static double updateEnvelope(double value, double envelope, boolean peak) {
            double coefficient;
            if (peak ? value >= envelope : value <= envelope) {
                coefficient = 0.70;
            } else {
                coefficient = 0.00009;
            }
            return value * coefficient + envelope * (1.0 - coefficient);
        }
    }

    private static final class ToneDetector {
        private final double _phaseStep;
        private final double[] _iHistory;
        private final double[] _qHistory;

        private double _phase;
        private double _iSum;
        private double _qSum;
        private double _amplitude;
        private int _historyPosition;
        private int _historyCount;

        private ToneDetector(int sampleRate, int frequency, int filterLength) {
            _phaseStep = 2.0 * Math.PI * frequency / sampleRate;
            _iHistory = new double[filterLength];
            _qHistory = new double[filterLength];
        }

        private double process(double sample) {
            _phase += _phaseStep;
            if (_phase >= 2.0 * Math.PI) {
                _phase -= 2.0 * Math.PI;
            }

            double iValue = sample * Math.cos(_phase);
            double qValue = sample * Math.sin(_phase);
            if (_historyCount == _iHistory.length) {
                _iSum -= _iHistory[_historyPosition];
                _qSum -= _qHistory[_historyPosition];
            } else {
                _historyCount++;
            }

            _iHistory[_historyPosition] = iValue;
            _qHistory[_historyPosition] = qValue;
            _iSum += iValue;
            _qSum += qValue;
            _historyPosition = (_historyPosition + 1) % _iHistory.length;
            _amplitude = Math.hypot(_iSum, _qSum) / _historyCount;
            return _amplitude;
        }

        private double getAmplitude() {
            return _amplitude;
        }
    }

    private static final class SlicerState {
        private final double _baseClockStep;
        private final int _samplesPerSymbol;

        private double _clockPhase;
        private double _clockStep;
        private boolean _previousDecision;
        private boolean _hasPreviousDecision;
        private int _goodTransitionCount;

        private SlicerState(int bitRate, int sampleRate, int samplesPerSymbol) {
            _baseClockStep = (double) bitRate / sampleRate;
            _clockStep = _baseClockStep;
            _samplesPerSymbol = samplesPerSymbol;
        }

        private boolean process(double metric) {
            boolean decision = metric >= 0.0;
            boolean previousPhaseBeforeSample = _clockPhase < 0.5;
            _clockPhase += _clockStep;
            if (_clockPhase >= 1.0) {
                _clockPhase -= 1.0;
            }
            boolean emitBit = previousPhaseBeforeSample && _clockPhase >= 0.5;

            if (_hasPreviousDecision && decision != _previousDecision) {
                double phaseError = _clockPhase > 0.5 ? _clockPhase - 1.0 : _clockPhase;
                double inertia = _goodTransitionCount >= 8
                        ? PLL_LOCKED_INERTIA : PLL_SEARCHING_INERTIA;
                _clockPhase -= phaseError * (1.0 - inertia);
                _clockStep += phaseError * PLL_RATE_GAIN / _samplesPerSymbol;
                _clockStep = Math.max(_baseClockStep * 0.995,
                        Math.min(_baseClockStep * 1.005, _clockStep));
                if (Math.abs(phaseError) < 0.15) {
                    _goodTransitionCount = Math.min(16, _goodTransitionCount + 1);
                } else {
                    _goodTransitionCount = 0;
                }
            }

            _previousDecision = decision;
            _hasPreviousDecision = true;
            return emitBit;
        }
    }
}
