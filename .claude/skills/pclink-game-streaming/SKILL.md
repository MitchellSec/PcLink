---
name: pclink-game-streaming
description: Gamer mode rules for PC Link (virtual controls, Bluetooth gamepads, mapping profiles, gamepad forwarding, low-latency streaming). Use when working on game mode on Android or Windows.
---
# Game streaming
- Landscape, immersive full screen, PERFORMANCE quality by default, overlay with FPS/RTT toggle.
- Virtual controls: two sticks, D-pad, ABXY, LB/RB, LT/RT, Start/Select; size, position, opacity per profile.
- Bluetooth: map KeyEvent/MotionEvent axes (AXIS_X/Y/Z/RZ/LTRIGGER/RTRIGGER/HAT_X/HAT_Y) to the 16-byte gamepad packet.
- Vibration: forward rumble back to Android when the Windows virtual pad reports it.
- Windows: ViGEm-class signed driver only with explicit consent; otherwise keyboard/mouse mapping profile.
- No anti-cheat bypass; document known limitations.
## Validation
Unit tests for packet encoding and mapping; manual test with a real Bluetooth controller recorded.
