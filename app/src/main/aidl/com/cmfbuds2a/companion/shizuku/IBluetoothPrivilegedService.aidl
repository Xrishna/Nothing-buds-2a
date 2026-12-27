package com.cmfbuds2a.companion.shizuku;

interface IBluetoothPrivilegedService {
    int getUid();
    boolean forceStopPackage(String packageName);
    boolean disconnectDevice(String macAddress);
    boolean reconnectDevice(String macAddress);
    boolean setHeadsetProfileEnabled(String macAddress, boolean enabled);
    boolean setA2dpCodecPreference(String macAddress, int codecType, int sampleRate, int bitsPerSample, int channelMode);
    boolean isAudioActivelyPlaying();
    String runShellReadOnly(String command);
    boolean setDisableAbsoluteVolume(boolean disabled);
    void destroy();
}
