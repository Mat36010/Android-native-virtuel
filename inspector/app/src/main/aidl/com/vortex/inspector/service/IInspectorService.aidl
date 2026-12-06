package com.vortex.inspector.service;

import android.os.ParcelFileDescriptor;

interface IInspectorService {
    boolean ping();
    String exec(in String[] cmd, long timeoutMs);
    ParcelFileDescriptor stream(in String[] cmd);
    oneway void destroy();
}
