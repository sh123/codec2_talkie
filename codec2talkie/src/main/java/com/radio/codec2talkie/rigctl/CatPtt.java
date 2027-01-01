package com.radio.codec2talkie.rigctl;

import android.content.Context;

import com.radio.codec2talkie.transport.Transport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class CatPtt implements RigCtl {
    private final byte[] _pttOnCommand;
    private final byte[] _pttOffCommand;
    private Transport _transport;

    private CatPtt(String pttOnCommand, String pttOffCommand) {
        _pttOnCommand = pttOnCommand.getBytes(StandardCharsets.US_ASCII);
        _pttOffCommand = pttOffCommand.getBytes(StandardCharsets.US_ASCII);
    }

    static CatPtt forModel(String rigName) {
        switch (rigName) {
            case "YaesuFt450":
                return new CatPtt("TX1;", "TX0;");
            case "YaesuFt950":
            case "YaesuFt2000":
            case "YaesuFt891":
            case "YaesuFt991":
            case "YaesuFtDx10":
            case "YaesuFtDx101":
                return new CatPtt("MX1;", "MX0;");
            case "KenwoodTk90":
                return new CatPtt("TX\r", "RX\r");
            case "KenwoodTs480":
            case "KenwoodTs590":
            case "QrpLabsQdx":
                return new CatPtt("TX1;", "RX;");
            case "KenwoodTs570":
                return new CatPtt("TX;", "RX;");
            case "KenwoodTs2000":
                return new CatPtt("TX0;", "RX;");
            case "ElecraftK3":
                return new CatPtt("TX;", "RX;");
            case "TruSDX":
                return new CatPtt(";TX0;", ";RX;");
            default:
                return null;
        }
    }

    @Override
    public void initialize(Transport transport, Context context, RigCtlCallback protocolCallback) {
        _transport = transport;
    }

    @Override
    public void pttOn() throws IOException {
        write(_pttOnCommand);
    }

    @Override
    public void pttOff() throws IOException {
        write(_pttOffCommand);
    }

    private void write(byte[] command) throws IOException {
        int bytesWritten = _transport.write(command);
        if (bytesWritten != command.length) {
            throw new IOException("Incomplete CAT PTT command write: " + bytesWritten
                    + " of " + command.length + " bytes");
        }
    }
}
