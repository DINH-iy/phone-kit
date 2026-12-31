package android.media;

public final class AudioFocusInfo {
    private AudioFocusInfo() {}

    public native int getClientUid();
    public native String getClientId();
    public native int getGainRequest();
    public native int getFlags();
}
