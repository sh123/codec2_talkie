package com.radio.codec2talkie.rigctl;

public final class IcomAddressRig extends Icom {
    private final byte _civAddress;

    private IcomAddressRig(int civAddress) {
        _civAddress = (byte)civAddress;
    }

    static IcomAddressRig forModel(String rigName) {
        switch (rigName) {
            case "IcomIc705": return new IcomAddressRig(0xa4);
            case "IcomIc7400": return new IcomAddressRig(0x66);
            case "IcomIc7410": return new IcomAddressRig(0x50);
            case "IcomIc746": return new IcomAddressRig(0x56);
            case "IcomIc746Pro": return new IcomAddressRig(0x66);
            case "IcomIc756Pro": return new IcomAddressRig(0x5c);
            case "IcomIc756Pro2": return new IcomAddressRig(0x64);
            case "IcomIc756Pro3": return new IcomAddressRig(0x6e);
            case "IcomIc7600": return new IcomAddressRig(0x7a);
            case "IcomIc7610": return new IcomAddressRig(0x98);
            case "IcomIc7700": return new IcomAddressRig(0x74);
            case "IcomIc7800": return new IcomAddressRig(0x6a);
            case "IcomIc7850":
            case "IcomIc7851": return new IcomAddressRig(0x8e);
            case "IcomIc9100": return new IcomAddressRig(0x7c);
            case "IcomIc9700": return new IcomAddressRig(0xa2);
            case "IcomIc706Mkii": return new IcomAddressRig(0x4e);
            case "IcomIc706Mkiig": return new IcomAddressRig(0x58);
            case "IcomIc703": return new IcomAddressRig(0x68);
            case "IcomIc707": return new IcomAddressRig(0x3e);
            case "IcomIc718": return new IcomAddressRig(0x5e);
            case "IcomIc725": return new IcomAddressRig(0x28);
            case "IcomIc775": return new IcomAddressRig(0x46);
            case "IcomIc78": return new IcomAddressRig(0x62);
            case "IcomIc910h": return new IcomAddressRig(0x60);
            case "XieguG90":
            case "XieguG106c":
            case "XieguX5105":
            case "XieguX108": return new IcomAddressRig(0x70);
            default:
                return null;
        }
    }

    @Override
    protected byte getCivAddress() {
        return _civAddress;
    }
}
