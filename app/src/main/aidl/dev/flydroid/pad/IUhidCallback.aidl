package dev.flydroid.pad;

interface IUhidCallback {
    // An output or feature report the kernel driver sent to the virtual device.
    // rtype: 0 = feature, 1 = output, 2 = input (uhid's numbering).
    oneway void onOutput(in byte[] data, int rtype) = 1;

    // uhid event type: 2 START, 3 STOP, 4 OPEN, 5 CLOSE, or -1 for a read error.
    oneway void onState(int event) = 2;
}
