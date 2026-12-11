package dev.flydroid.pad;

import dev.flydroid.pad.IUhidCallback;

// Runs in a separate process started by Shizuku (shell uid, or root).
// It owns /dev/uhid and the virtual gamepad created through it.
interface IUhidService {
    // Called by Shizuku when the service is stopped (the number is fixed by Shizuku).
    void destroy() = 16777114;

    // Check that /dev/uhid can be opened. Returns "" on success, otherwise an error message.
    String probe() = 1;

    // Create the virtual HID device. `features` is a list of feature reports the
    // kernel driver may ask for, packed as [id, lenLo, lenHi, data...] repeated.
    // Returns "" on success, otherwise an error message.
    String create(String name, int bus, int vendor, int product, int version,
                  in byte[] descriptor, in byte[] features) = 2;

    // Send one input report (exactly as described by the descriptor).
    oneway void input(in byte[] report) = 3;

    // Remove the virtual device.
    void close() = 4;

    // Output reports (rumble, LEDs) and device state changes go here.
    void setCallback(IUhidCallback callback) = 5;
}
