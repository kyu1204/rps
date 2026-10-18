# chiaki-ng (library only)

The PS5 Remote Play engine of RPS: libchiaki from [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng) at commit `c8bea26`, cut down to what the Quest app builds (`lib`, `cmake`, `third-party`). The rest of chiaki-ng (desktop GUI, its own Android app, Switch port, tests) is left out. Like upstream, it is free software under the [AGPL-3.0 with the OpenSSL exception](COPYING).

Changed for RPS on 2026-10-19:

- `lib/CMakeLists.txt`: link libevent only off Android, where the code uses it, so the library builds without chiaki-ng's Android app.
- `lib/src/regist.c`: resend the console search every 0.5 s for 6 s and wait 8 s for answers, instead of one packet and 3 s. On the Quest's Wi-Fi most pairing attempts failed before.

The third-party libraries are git submodules, so clone with `--recursive`. To update, copy these folders from a newer chiaki-ng and apply the two changes again.
