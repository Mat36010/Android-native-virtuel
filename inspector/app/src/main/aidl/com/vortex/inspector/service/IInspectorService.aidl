package com.vortex.inspector.service;

import android.os.ParcelFileDescriptor;

interface IInspectorService {
    String exec(in String[] cmd, long timeoutMs);
    ParcelFileDescriptor stream(in String[] cmd);
    oneway void destroy();
}
