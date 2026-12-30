package com.perfx.monitor;

interface ITelemetryService {
    void destroy() = 16777114;
    int[] readTelemetry(String sensorName, int flags, String foregroundPackage) = 1;
    String[] listThermalSensors() = 2;
    String getForegroundPackage() = 3;
    void setFpsEnabled(boolean enabled) = 4;
}