package com.radio.codec2talkie.rigctl;

import com.radio.codec2talkie.transport.Transport;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

public class CatPttTest {
    @Test
    public void kenwoodTs590WritesModelSpecificPttCommands() throws IOException {
        assertCommands("KenwoodTs590", "TX1;", "RX;");
        assertCommands("KenwoodTs2000", "TX0;", "RX;");
        assertCommands("KenwoodTs570", "TX;", "RX;");
        assertCommands("KenwoodTk90", "TX\r", "RX\r");
        assertCommands("YaesuFt950", "MX1;", "MX0;");
        assertCommands("ElecraftK3", "TX;", "RX;");
        assertCommands("QrpLabsQdx", "TX1;", "RX;");
        assertCommands("TruSDX", ";TX0;", ";RX;");
        assertCommands("YaesuFt450", "TX1;", "TX0;");
    }

    @Test
    public void icomProfileUsesSelectedCivAddress() throws IOException {
        IcomAddressRig rig = IcomAddressRig.forModel("IcomIc705");
        RecordingTransport transport = new RecordingTransport();
        rig.initialize(transport, null, null);

        rig.pttOn();

        assertEquals(1, transport.writes.size());
        assertArrayEquals(new byte[]{
                (byte)0xfe, (byte)0xfe, (byte)0xa4, (byte)0xe0,
                0x1c, 0x00, 0x01, (byte)0xfd
        }, transport.writes.get(0));
    }

    @Test
    public void unknownProfilesAreNotSilentlyMapped() {
        assertNull(CatPtt.forModel("UnknownRadio"));
        assertNull(IcomAddressRig.forModel("UnknownRadio"));
    }

    @Test
    public void incompleteCommandWriteIsReported() throws IOException {
        CatPtt rig = CatPtt.forModel("KenwoodTk90");
        RecordingTransport transport = new RecordingTransport();
        transport.writeResult = 1;
        rig.initialize(transport, null, null);

        try {
            rig.pttOn();
            fail("Expected incomplete CAT write to fail");
        } catch (IOException expected) {
            assertEquals("Incomplete CAT PTT command write: 1 of 3 bytes", expected.getMessage());
        }
    }

    private static byte[] ascii(String value) {
        return value.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static void assertCommands(String rigName, String pttOn, String pttOff) throws IOException {
        CatPtt rig = CatPtt.forModel(rigName);
        RecordingTransport transport = new RecordingTransport();
        rig.initialize(transport, null, null);
        rig.pttOn();
        rig.pttOff();

        assertEquals(rigName, 2, transport.writes.size());
        assertArrayEquals(rigName, ascii(pttOn), transport.writes.get(0));
        assertArrayEquals(rigName, ascii(pttOff), transport.writes.get(1));
    }

    private static final class RecordingTransport implements Transport {
        private final List<byte[]> writes = new ArrayList<>();
        private int writeResult = Integer.MIN_VALUE;

        @Override
        public String name() {
            return "test";
        }

        @Override
        public int read(byte[] data) {
            return 0;
        }

        @Override
        public int write(byte[] data) {
            writes.add(data.clone());
            return writeResult == Integer.MIN_VALUE ? data.length : writeResult;
        }

        @Override
        public int read(short[] data) {
            return 0;
        }

        @Override
        public int write(short[] data) {
            return 0;
        }

        @Override
        public void close() {
        }
    }
}
