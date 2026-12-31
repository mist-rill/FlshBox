package com.fish.shot;

interface IRecord {
    void destroy() = 16777114;
    String startRecord(String path, int fps) = 2;
    String stopRecord() = 3;
}
