package org.dualremote.agent;

import android.os.ParcelFileDescriptor;

interface IScreenshotCapture {
    boolean capture(in ParcelFileDescriptor output, boolean preferJpeg) = 0;
    void destroy() = 16777114;
}
