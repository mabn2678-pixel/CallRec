package com.mohammed.callrec;

import android.os.ParcelFileDescriptor;

interface IRecorderUserService {
    void destroy() = 16777114;
    int getUid() = 1;
    String describe() = 2;
    void startCapture(in ParcelFileDescriptor fd, int seconds, int sampleRate) = 3;
    void stopCapture() = 4;
    boolean isCapturing() = 5;
    int getPeakLevel() = 6;
    int getBytesWritten() = 7;
    String lastError() = 8;
    String state() = 9;
    void startCaptureFormat(in ParcelFileDescriptor fd, int seconds, int sampleRate, String container) = 10;
}
