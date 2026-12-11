# Third-party notices

Flydroid PAD is an unofficial app. It is not affiliated with, authorized by, or endorsed by
Flydigi. "Flydigi", "Space Station" and "Vader" are trademarks of their respective owners and are
used only to identify compatible hardware.

## OpenFlydigi

The Flydigi controller protocol used here (packet framing, settings, profile and lighting layouts,
the stick-curve compiler and the lighting frame generators) was ported to Kotlin from OpenFlydigi:
https://github.com/mkaliaha/openflydigi

- `PROTOCOL.md` and `docs/protocol/` — CC0-1.0
- `flydigi/device.py`, `blobs.py`, `mapping.py`, `lighting.py`, `motion.py`, `ds5.py`, `ds5_usb.py` — MIT

```
MIT License

Copyright (c) 2026 Mikalai Kaliaha

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
associated documentation files (the "Software"), to deal in the Software without restriction, including
without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the
following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial
portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO
EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER
IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE
USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## inputtino

The DualSense input/output report layouts (via OpenFlydigi's `ds5.py`) and the placeholder pairing
addresses in feature report 0x09 come from inputtino:
https://github.com/games-on-whales/inputtino

```
MIT License

Copyright (c) 2021-2024 Games on Whales
https://github.com/games-on-whales/

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Other references (no code copied)

- SDL `src/joystick/hidapi/SDL_hidapi_flydigi.c` (zlib) — Vader 5 Pro command/report details
- flydigi-vader5 by BANANASJIM — Vader 5 Pro USB interface layout and the extended button bits
- Shizuku API (Apache-2.0) — https://github.com/RikkaApps/Shizuku-API
