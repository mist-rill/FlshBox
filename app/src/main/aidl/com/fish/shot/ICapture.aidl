package com.fish.shot;

interface ICapture {
    void destroy() = 16777114;
    ParcelFileDescriptor capture() = 2;
    String startRecord(String path) = 3;
    String stopRecord() = 4;
}
