#!/usr/bin/env python3
"""
GameStream Input Receiver

Receives UDP packets from the Android GameStream app and simulates
the corresponding keyboard/mouse input on the host PC.

Both keyboard and mouse use python-evdev UInput to inject real kernel-level
EV_KEY / EV_REL events, so they work with raw-input games and web browsers
that reject synthetic X11 events.

Protocol (matches InputSender.kt):
  Byte 0:   0x49 ('I' magic)
  Byte 1:   event type
  Bytes 2+: event-type-specific payload

Event types:
  0x01  Key down        payload: 2 bytes — evdev keycode (u16 BE)
  0x02  Key up          payload: 2 bytes — evdev keycode (u16 BE)
  0x03  Mouse move      payload: 4 bytes — dx (s16 BE), dy (s16 BE)
  0x04  Mouse btn down  payload: 2 bytes — evdev button code (u16 BE)
  0x05  Mouse btn up    payload: 2 bytes — evdev button code (u16 BE)
  0x06  Mouse scroll    payload: 4 bytes — dx (s16 BE), dy (s16 BE)
  0x07  Tap             payload: 4 bytes — norm_x (u16 BE, 0-65535), norm_y (u16 BE, 0-65535)

Usage:
  pip install pynput python-evdev
  python pc/input_receiver.py [--port 5401]
"""

import argparse
import socket
import struct

from evdev import UInput, ecodes as e
from pynput.mouse import Controller as _MouseAbs

MAGIC = 0x49
TYPE_KEY_DOWN    = 0x01
TYPE_KEY_UP      = 0x02
TYPE_MOUSE_MOVE  = 0x03
TYPE_MOUSE_DOWN  = 0x04
TYPE_MOUSE_UP    = 0x05
TYPE_MOUSE_SCROLL = 0x06
TYPE_TAP         = 0x07
DEFAULT_PORT = 5401

# Evdev button code -> evdev BTN_* constant for the uinput device
MOUSE_BUTTON_MAP = {
    0x110: e.BTN_LEFT,    # BTN_LEFT
    0x111: e.BTN_RIGHT,   # BTN_RIGHT
    0x112: e.BTN_MIDDLE,  # BTN_MIDDLE
}

# UInput capabilities for the virtual mouse device
_MOUSE_CAP = {
    e.EV_REL: [e.REL_X, e.REL_Y, e.REL_WHEEL, e.REL_HWHEEL],
    e.EV_KEY: [e.BTN_LEFT, e.BTN_RIGHT, e.BTN_MIDDLE],
}

# All evdev keycodes the Android app can send (mirrors PcKeyMap.kt).
# These are raw Linux input-event-codes.h values — passed directly to the
# UInput virtual keyboard, so no translation layer is needed.
_KEY_CODES = [
    # Row 1 — number keys
    1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14,
    # Row 2
    15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25,
    # Row 3
    30, 31, 32, 33, 34, 35, 36, 37, 38, 39,
    # Row 4
    42, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54,
    # Bottom row
    29, 56, 57, 100, 97,
    # Arrow keys
    103, 108, 105, 106,
    # Function keys
    59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 87, 88,
    # Misc
    28, 111, 102, 107, 104, 109, 110,
]
_VALID_KEYCODES = set(_KEY_CODES)

# UInput capabilities for the virtual keyboard device
_KBD_CAP = {e.EV_KEY: _KEY_CODES}


def parse_packet(data):
    """Parse an input packet. Returns (event_type, payload_bytes) or None."""
    if len(data) < 2 or data[0] != MAGIC:
        return None
    return data[1], data[2:]


def main():
    parser = argparse.ArgumentParser(description="GameStream PC input receiver")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT,
                        help=f"UDP port to listen on (default {DEFAULT_PORT})")
    parser.add_argument("--screen-width",  type=int, default=1920,
                        help="PC screen width in pixels for tap positioning (default 1920)")
    parser.add_argument("--screen-height", type=int, default=1080,
                        help="PC screen height in pixels for tap positioning (default 1080)")
    args = parser.parse_args()

    vkbd      = UInput(_KBD_CAP,   name='gamestream-kbd')
    vmouse    = UInput(_MOUSE_CAP, name='gamestream-mouse')
    mouse_abs = _MouseAbs()

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("0.0.0.0", args.port))
    print(f"Listening for GameStream input on UDP port {args.port}  (Ctrl+C to stop)")

    try:
        while True:
            data, addr = sock.recvfrom(16)
            ip = addr[0]

            parsed = parse_packet(data)
            if parsed is None:
                continue

            event_type, payload = parsed

            # --- Keyboard events ---
            if event_type in (TYPE_KEY_DOWN, TYPE_KEY_UP):
                if len(payload) < 2:
                    continue
                keycode = struct.unpack_from('>H', payload)[0]
                if keycode not in _VALID_KEYCODES:
                    print(f"  [{ip}] unknown evdev keycode {keycode}")
                    continue
                value = 1 if event_type == TYPE_KEY_DOWN else 0
                vkbd.write(e.EV_KEY, keycode, value)
                vkbd.syn()
                action = "press  " if value else "release"
                print(f"  [{ip}] key {action} {e.KEY.get(keycode, keycode)}")

            # --- Mouse move ---
            elif event_type == TYPE_MOUSE_MOVE:
                if len(payload) < 4:
                    continue
                dx, dy = struct.unpack_from('>hh', payload)
                vmouse.write(e.EV_REL, e.REL_X, dx)
                vmouse.write(e.EV_REL, e.REL_Y, dy)
                vmouse.syn()
                print(f"  [{ip}] mouse move  dx={dx:+d} dy={dy:+d}")

            # --- Mouse button events ---
            elif event_type in (TYPE_MOUSE_DOWN, TYPE_MOUSE_UP):
                if len(payload) < 2:
                    continue
                btn_code = struct.unpack_from('>H', payload)[0]
                btn = MOUSE_BUTTON_MAP.get(btn_code)
                if btn is None:
                    print(f"  [{ip}] unknown mouse button code 0x{btn_code:03x}")
                    continue
                value = 1 if event_type == TYPE_MOUSE_DOWN else 0
                vmouse.write(e.EV_KEY, btn, value)
                vmouse.syn()
                action = "press  " if value else "release"
                print(f"  [{ip}] mouse {action} 0x{btn_code:03x}")

            # --- Mouse scroll ---
            elif event_type == TYPE_MOUSE_SCROLL:
                if len(payload) < 4:
                    continue
                dx, dy = struct.unpack_from('>hh', payload)
                if dy:
                    vmouse.write(e.EV_REL, e.REL_WHEEL, dy)
                if dx:
                    vmouse.write(e.EV_REL, e.REL_HWHEEL, dx)
                vmouse.syn()
                print(f"  [{ip}] mouse scroll dx={dx:+d} dy={dy:+d}")

            # --- Tap (absolute position + left click) ---
            elif event_type == TYPE_TAP:
                if len(payload) < 4:
                    continue
                norm_x, norm_y = struct.unpack_from('>HH', payload)
                x = int(norm_x * args.screen_width  / 65535)
                y = int(norm_y * args.screen_height / 65535)
                mouse_abs.position = (x, y)
                vmouse.write(e.EV_KEY, e.BTN_LEFT, 1)
                vmouse.syn()
                vmouse.write(e.EV_KEY, e.BTN_LEFT, 0)
                vmouse.syn()
                print(f"  [{ip}] tap       ({x}, {y})")

            else:
                print(f"  [{ip}] unknown event type 0x{event_type:02x}")

    except KeyboardInterrupt:
        print("\nStopped.")
    finally:
        sock.close()
        vkbd.close()
        vmouse.close()


if __name__ == "__main__":
    main()
