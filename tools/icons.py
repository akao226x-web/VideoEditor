#!/usr/bin/env python3
"""The app's icon set, kept in one place so every icon (old and new) has the same look.

Run from the repository root:  python3 tools/icons.py
It writes app/src/main/res/drawable/ic_*.xml (and, with --sheet FILE, an HTML sheet to look at them).

The look: a 24x24 grid, round 1.8 strokes, and a soft body (the same colour at 30%) behind the lines.
The app tints icons with one colour; the soft body stays soft because tinting keeps transparency.
"""
import os
import sys

COLOR = "#D9C4FF"
OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "drawable")


def S(d, w=1.8):
    """A line."""
    return ("stroke", d, w)


def F(d):
    """A solid shape."""
    return ("fill", d, 1.0)


def T(d):
    """The soft body behind the lines."""
    return ("fill", d, 0.3)


def circle(x, y, r):
    return f"M{x - r},{y}a{r},{r} 0 1,0 {2 * r},0a{r},{r} 0 1,0 {-2 * r},0z"


def rect(x, y, w, h, r=0):
    if not r:
        return f"M{x},{y}h{w}v{h}h{-w}z"
    return (f"M{x + r},{y}h{w - 2 * r}a{r},{r} 0 0,1 {r},{r}v{h - 2 * r}a{r},{r} 0 0,1 {-r},{r}"
            f"h{-(w - 2 * r)}a{r},{r} 0 0,1 {-r},{-r}v{-(h - 2 * r)}a{r},{r} 0 0,1 {r},{-r}z")


def diamond(x, y, r):
    return f"M{x},{y - r}L{x + r},{y}L{x},{y + r}L{x - r},{y}z"


def arrow(x1, y1, x2, y2, head=3.2):
    """A line with an arrow head at (x2, y2); only straight up, down, left or right."""
    d = f"M{x1},{y1}L{x2},{y2}"
    if y1 == y2:
        k = head if x2 > x1 else -head
        d += f"M{x2 - k},{y2 - head}L{x2},{y2}L{x2 - k},{y2 + head}"
    else:
        k = head if y2 > y1 else -head
        d += f"M{x2 - head},{y2 - k}L{x2},{y2}L{x2 + head},{y2 - k}"
    return d


CAM_BODY = rect(2.5, 6.5, 13, 11, 3)
FRAME = "M3,8V5a2,2 0 0,1 2,-2h3M16,3h3a2,2 0 0,1 2,2v3M21,16v3a2,2 0 0,1 -2,2h-3M8,21H5a2,2 0 0,1 -2,-2v-3"
LENS = circle(10.5, 10.5, 6.5)
SPEAKER = "M4,9.5h3l4.5,-4v13l-4.5,-4H4a1,1 0 0,1 -1,-1v-3a1,1 0 0,1 1,-1z"
PICTURE = rect(3, 4.5, 18, 15, 3)
HILLS = "M4,17l5,-5 4,4 2.5,-2.5 4.5,4.5"

ICONS = {
    # ---- the main tools ----
    "add": [T(circle(12, 12, 9)), S(circle(12, 12, 9)), S("M12,8v8M8,12h8", 2.2)],
    "effect": [T("M10,4l1.8,5.2L17,11l-5.2,1.8L10,18l-1.8,-5.2L3,11l5.2,-1.8z"),
               S("M10,4l1.8,5.2L17,11l-5.2,1.8L10,18l-1.8,-5.2L3,11l5.2,-1.8z"),
               F("M18,14l0.9,2.6L21.5,17.5l-2.6,0.9L18,21l-0.9,-2.6 -2.6,-0.9 2.6,-0.9z"),
               F(circle(18.5, 5, 1.4))],
    "cut": [T(circle(6, 17.5, 3)), T(circle(18, 17.5, 3)), S(circle(6, 17.5, 3)), S(circle(18, 17.5, 3)),
            S("M8,15.3L18,3M16,15.3L6,3")],
    "delete": [T("M6,7h12l-1,12a2,2 0 0,1 -2,1.8H9a2,2 0 0,1 -2,-1.8z"),
               S("M6,7l1,12a2,2 0 0,0 2,1.8h6a2,2 0 0,0 2,-1.8L18,7M4,7h16M9,7V5a1.5,1.5 0 0,1 1.5,-1.5h3A1.5,1.5 0 0,1 15,5v2M10,11v6M14,11v6")],
    "copy": [T(rect(8, 8, 12, 12, 3)), S(rect(8, 8, 12, 12, 3)),
             S("M16,8V6a2,2 0 0,0 -2,-2H6a2,2 0 0,0 -2,2v8a2,2 0 0,0 2,2h2")],
    "layers": [T("M12,3l9,4.8 -9,4.8 -9,-4.8z"), S("M12,3l9,4.8 -9,4.8 -9,-4.8z"),
               S("M3,12.2l9,4.8 9,-4.8M3,16.4l9,4.8 9,-4.8")],
    "layer": [T("M12,4l9,5 -9,5 -9,-5z"), S("M12,4l9,5 -9,5 -9,-5z"), S("M3,15l9,5 9,-5")],
    "swap": [S(arrow(4, 8, 19, 8)), S(arrow(20, 16, 5, 16))],
    "text": [T(rect(3, 3, 18, 18, 4)), S("M7,8.5V7h10v1.5M12,7v10M9.5,17h5", 2)],
    "shapes": [T("M7,3l4.5,8h-9z"), S("M7,3l4.5,8h-9z"), T(circle(17, 7, 4)), S(circle(17, 7, 4)),
               T(rect(6, 14, 12, 7, 2)), S(rect(6, 14, 12, 7, 2))],
    "mic": [T(rect(9, 3, 6, 11, 3)), S(rect(9, 3, 6, 11, 3)), S("M5.5,11a6.5,6.5 0 0,0 13,0M12,17.5V21M8.5,21h7")],
    "voice": [T(circle(8.5, 8, 3.5)), S(circle(8.5, 8, 3.5)), S("M2.5,20a6,6 0 0,1 12,0"),
              S("M15.5,8a4,4 0 0,1 0,5M18.2,5.8a8,8 0 0,1 0,9.4")],
    "music": [T(circle(7, 17.5, 3)), T(circle(17, 15.5, 3)), S(circle(7, 17.5, 3)), S(circle(17, 15.5, 3)),
              S("M10,17.5V5.5l10,-2.5v12.5M10,9.5l10,-2.5")],
    "extract_audio": [T(rect(2.5, 6, 10, 12, 2.5)), S(rect(2.5, 6, 10, 12, 2.5)), F("M6,9.5l4,2.5 -4,2.5z"),
                      S(circle(17, 17, 2)), S("M19,17V7l3,1.5")],
    "volume": [T(SPEAKER), S(SPEAKER), S("M15.5,9a4.5,4.5 0 0,1 0,6M18.2,6.3a8.5,8.5 0 0,1 0,11.4")],
    "speed": [T("M4,18a9,9 0 1,1 16,0z"), S("M4,18a9,9 0 1,1 16,0"), S("M12,14l4.5,-5", 2), F(circle(12, 14, 1.8))],
    "cutout": [S("M4,8V6a2,2 0 0,1 2,-2h2M11,4h2M16,4h2a2,2 0 0,1 2,2v2M20,11v2M4,11v2M4,16v2a2,2 0 0,0 2,2h1M20,16v2a2,2 0 0,1 -2,2h-1"),
               T(circle(12, 9.5, 3)), S(circle(12, 9.5, 3)), T("M7,20a5,5.5 0 0,1 10,0z"), S("M7,20a5,5.5 0 0,1 10,0")],
    "chroma": [T("M12,3c3.6,4.3 6,7.6 6,11a6,6 0 0,1 -12,0c0,-3.4 2.4,-6.7 6,-11z"),
               S("M12,3c3.6,4.3 6,7.6 6,11a6,6 0 0,1 -12,0c0,-3.4 2.4,-6.7 6,-11z"), S("M4,4l16,16", 2)],
    "adjust": [S("M4,6.5h16M4,12h16M4,17.5h16"), F(circle(9, 6.5, 2.4)), F(circle(15.5, 12, 2.4)), F(circle(8, 17.5, 2.4))],
    "track": [T(circle(12, 12, 4)), S(circle(12, 12, 4)), F(circle(12, 12, 1.5)), S(FRAME)],
    "follow": [T(circle(15, 8, 4)), S(circle(15, 8, 4)), S("M3,20c3,0 3,-4 6,-4s2,-3 3,-4", 1.8), F(circle(3.5, 20, 1.6))],
    "expand": [F(circle(5.5, 12, 2)), F(circle(12, 12, 2)), F(circle(18.5, 12, 2))],
    "freeze": [S("M12,3v18M4.2,7.5l15.6,9M19.8,7.5L4.2,16.5M9.5,4.5L12,7l2.5,-2.5M9.5,19.5L12,17l2.5,2.5")],
    "rotate": [T(rect(4, 11, 11, 9, 2.5)), S(rect(4, 11, 11, 9, 2.5)), S("M8,6h6a5,5 0 0,1 5,5v3M10.5,3L7.5,6l3,3")],
    "reset": [S("M5,12a7,7 0 1,0 2,-4.9M7,3v4.5h4.5", 2)],
    "resize": [T(rect(3, 9, 12, 12, 3)), S(rect(3, 9, 12, 12, 3)), S("M13,4h7v7M20,4l-7,7")],
    "crop": [S("M7,2.5V15a2,2 0 0,0 2,2h12.5M2.5,7H15a2,2 0 0,1 2,2v12.5", 2)],
    "chevron": [S("M14.5,5L8,12l6.5,7", 2.4)],
    "curve": [S("M4,4v16h16"), S("M6,18C13,18 11,6 19,6", 2), F(circle(6, 18, 1.8)), F(circle(19, 6, 1.8))],
    "key": [T(diamond(12, 12, 9)), S(diamond(12, 12, 9)), F(diamond(12, 12, 3.5))],
    "zoom_in": [T(LENS), S(LENS), S("M15.5,15.5L21,21M10.5,7.5v6M7.5,10.5h6", 2)],
    "zoom_out": [T(LENS), S(LENS), S("M15.5,15.5L21,21M7.5,10.5h6", 2)],
    "play": [F("M8,5.6a1,1 0 0,1 1.5,-0.9l10,6.4a1,1 0 0,1 0,1.8l-10,6.4a1,1 0 0,1 -1.5,-0.9z")],
    "pause": [F(rect(6, 5, 4.2, 14, 1.4)), F(rect(13.8, 5, 4.2, 14, 1.4))],
    "undo": [S("M9,5L4,10l5,5M4,10h10a6,6 0 0,1 0,12h-3", 2)],
    "redo": [S("M15,5l5,5 -5,5M20,10H10a6,6 0 0,0 0,12h3", 2)],
    "fit": [T(rect(7, 7, 10, 10, 2)), S(rect(7, 7, 10, 10, 2)), S(FRAME)],
    "border": [S(rect(3, 3, 18, 18, 4), 2.4), T(rect(7.5, 7.5, 9, 9, 2)), S(rect(7.5, 7.5, 9, 9, 2), 1.4)],
    "filter": [T(circle(9, 9.5, 6)), S(circle(9, 9.5, 6)), S(circle(15, 9.5, 6)), S(circle(12, 15, 6))],
    "retouch": [T("M4,17.5l9.5,-9.5 3,3 -9.5,9.5a2.1,2.1 0 0,1 -3,-3z"), S("M4,17.5l9.5,-9.5 3,3 -9.5,9.5a2.1,2.1 0 0,1 -3,-3zM11.5,10l3,3"),
                F("M18,2.5l0.9,2.6 2.6,0.9 -2.6,0.9 -0.9,2.6 -0.9,-2.6 -2.6,-0.9 2.6,-0.9z"), F(circle(9, 5, 1.2))],
    "smarttext": [S(FRAME), S("M8,9V8h8v1M12,8v8M10,16h4", 1.8)],
    "photo": [T(PICTURE), S(PICTURE), S(HILLS), F(circle(15.5, 9, 1.8))],
    "draw": [T("M4,20l1,-5L16,4a2.1,2.1 0 0,1 3,0l1,1a2.1,2.1 0 0,1 0,3L9,19z"),
             S("M4,20l1,-5L16,4a2.1,2.1 0 0,1 3,0l1,1a2.1,2.1 0 0,1 0,3L9,19zM14,6l4,4")],
    "flip_h": [S("M12,3v18"), T("M9,7L3,17h6z"), S("M9,7L3,17h6z"), S("M15,7l6,10h-6z")],
    "flip_v": [S("M3,12h18"), T("M7,9L17,3v6z"), S("M7,9L17,3v6z"), S("M7,15l10,6v-6z")],
    "up": [S(arrow(12, 20, 12, 5, 6), 2.4)],
    "eraser": [T("M9,20L3.8,14.8a1.8,1.8 0 0,1 0,-2.5L8,8l8,8 -4,4z"),
               S("M9,20L3.8,14.8a1.8,1.8 0 0,1 0,-2.5l9,-9a1.8,1.8 0 0,1 2.5,0l5,5a1.8,1.8 0 0,1 0,2.5L12,20zM8,8l8,8M9,20h11")],
    "sticker": [T("M4,6a2,2 0 0,1 2,-2h12a2,2 0 0,1 2,2v8l-6,6H6a2,2 0 0,1 -2,-2z"),
                S("M4,6a2,2 0 0,1 2,-2h12a2,2 0 0,1 2,2v8l-6,6H6a2,2 0 0,1 -2,-2zM20,14h-4a2,2 0 0,0 -2,2v4"),
                F(circle(9, 9.5, 1.2)), F(circle(15, 9.5, 1.2)), S("M9,13q3,2.5 6,0", 1.5)],
    "template": [T(rect(3, 3, 8, 18, 2.5)), S(rect(3, 3, 8, 18, 2.5)), S(rect(13, 3, 8, 8, 2.5)), S(rect(13, 13, 8, 8, 2.5))],

    # ---- the virtual camera ----
    "camera": [T(CAM_BODY), S(CAM_BODY), S("M15.5,10.5l6,-3v9l-6,-3"), F(circle(9, 12, 2.2))],
    "cam_zoom_in": [S(FRAME), T(rect(8.5, 8.5, 7, 7, 1.5)), F("M5.5,5.5h4.5l-1.5,1.5 2.2,2.2 -1.5,1.5 -2.2,-2.2 -1.5,1.5zM18.5,18.5H14l1.5,-1.5 -2.2,-2.2 1.5,-1.5 2.2,2.2 1.5,-1.5zM18.5,5.5V10L17,8.5l-2.2,2.2 -1.5,-1.5 2.2,-2.2L14,5.5zM5.5,18.5V14L7,15.5l2.2,-2.2 1.5,1.5 -2.2,2.2 1.5,1.5z")],
    "cam_zoom_out": [S(FRAME), T(rect(6, 6, 12, 12, 2)), F("M11,11H6.5L8,9.5 5.8,7.3 7.3,5.8 9.5,8 11,6.5zM13,13h4.5L16,14.5l2.2,2.2 -1.5,1.5 -2.2,-2.2 -1.5,1.5zM13,11V6.5L14.5,8l2.2,-2.2 1.5,1.5L16,9.5l1.5,1.5zM11,13v4.5L9.5,16l-2.2,2.2 -1.5,-1.5L8,14.5 6.5,13z")],
    "cam_right": [T(rect(3, 5, 18, 14, 3)), S(rect(3, 5, 18, 14, 3)), S(arrow(7, 12, 17, 12, 4), 2.4)],
    "cam_left": [T(rect(3, 5, 18, 14, 3)), S(rect(3, 5, 18, 14, 3)), S(arrow(17, 12, 7, 12, 4), 2.4)],
    "cam_down": [T(rect(5, 3, 14, 18, 3)), S(rect(5, 3, 14, 18, 3)), S(arrow(12, 7, 12, 17, 4), 2.4)],
    "cam_roll": [T("M9,7.5l7.5,2 -2,7.5 -7.5,-2z"), S("M9,7.5l7.5,2 -2,7.5 -7.5,-2z"),
                 S("M20.5,9A9,9 0 0,0 6,4.8M6,2v3.2h3.3M3.5,15a9,9 0 0,0 14.5,4.2M18,22v-3.2h-3.3")],
    "cam_pulse": [S("M2,12h4l2.5,-7 4.5,14 3,-9 1.5,2H22", 2)],
    "cam_hit": [T("M12,2l2.4,5.6 5.9,-1.9 -2,5.8 5.2,3 -6,1.4 0.7,6 -5,-3.6 -4.6,4 0,-6.1 -6,-0.8 5,-3.4 -3,-5.3 6,1.3z"),
                S("M12,2l2.4,5.6 5.9,-1.9 -2,5.8 5.2,3 -6,1.4 0.7,6 -5,-3.6 -4.6,4 0,-6.1 -6,-0.8 5,-3.4 -3,-5.3 6,1.3z", 1.5)],
    "cam_hand": [T(rect(6.5, 6, 11, 12, 2.5)), S(rect(6.5, 6, 11, 12, 2.5)), F(circle(12, 12, 2.4)),
                 S("M3,8.5q-1.6,3.5 0,7M21,8.5q1.6,3.5 0,7")],
    "move_x": [S("M3,12h18M7,8l-4,4 4,4M17,8l4,4 -4,4", 2)],
    "move_y": [S("M12,3v18M8,7l4,-4 4,4M8,17l4,4 4,-4", 2)],
    "roll": [S("M5,13a7,7 0 1,0 2.5,-6.4M7,2.5l0.5,4.3 4.3,-0.4", 2), F(circle(12, 13, 2))],

    # ---- keys, confirm and close ----
    "key_add": [T(diamond(9.5, 13, 7.5)), S(diamond(9.5, 13, 7.5)), S("M18,2.5v7M14.5,6h7", 2.2)],
    "key_remove": [T(diamond(9.5, 13, 7.5)), S(diamond(9.5, 13, 7.5)), S("M14.5,6h7", 2.2)],
    "key_prev": [S("M7,5v14", 2.2), T(diamond(16, 12, 6)), S(diamond(16, 12, 6))],
    "key_next": [S("M17,5v14", 2.2), T(diamond(8, 12, 6)), S(diamond(8, 12, 6))],
    "clear": [T("M9,20L3.8,14.8a1.8,1.8 0 0,1 0,-2.5L8,8l8,8 -4,4z"),
              S("M9,20L3.8,14.8a1.8,1.8 0 0,1 0,-2.5l9,-9a1.8,1.8 0 0,1 2.5,0l5,5a1.8,1.8 0 0,1 0,2.5L12,20zM8,8l8,8M9,20h11")],
    "check": [S("M4.5,12.5l5,5L19.5,7", 2.6)],
    "close": [S("M6,6l12,12M18,6L6,18", 2.4)],
    "next": [S("M6,6l6,6 -6,6M13,6l6,6 -6,6", 2.2)],
    "prev": [S("M18,6l-6,6 6,6M11,6l-6,6 6,6", 2.2)],
    "edit": [S("M4,20l1,-4.5L15.5,5a2,2 0 0,1 2.8,0l0.7,0.7a2,2 0 0,1 0,2.8L8.5,19zM13.5,7l3.5,3.5M13,20h7")],
    "settings": [T(circle(12, 12, 6.5)), S(circle(12, 12, 6.5)), S(circle(12, 12, 2.4)),
                 S("M12,2.5v3M12,18.5v3M2.5,12h3M18.5,12h3M5.3,5.3l2.1,2.1M16.6,16.6l2.1,2.1M18.7,5.3l-2.1,2.1M7.4,16.6l-2.1,2.1", 2.2)],

    # ---- masks and tracking ----
    "mask_oval": [T(circle(12, 12, 8.5)), S(circle(12, 12, 8.5))],
    "mask_rect": [T(rect(3.5, 5.5, 17, 13, 2)), S(rect(3.5, 5.5, 17, 13, 2))],
    "mask_free": [T("M5,9c1,-6 8,-6 9,-2s7,1 6,7 -7,7 -9,4 -8,0 -6,-9z"), S("M5,9c1,-6 8,-6 9,-2s7,1 6,7 -7,7 -9,4 -8,0 -6,-9z")],
    "mask_points": [T("M12,4l8,6 -3,10H7L4,10z"), S("M12,4l8,6 -3,10H7L4,10z", 1.4),
                    F(circle(12, 4, 2)), F(circle(20, 10, 2)), F(circle(17, 20, 2)), F(circle(7, 20, 2)), F(circle(4, 10, 2))],
    "eye": [T("M2,12q4,-7 10,-7t10,7q-4,7 -10,7T2,12z"), S("M2,12q4,-7 10,-7t10,7q-4,7 -10,7T2,12z"), F(circle(12, 12, 3))],
    "eye_off": [S("M2,12q4,-7 10,-7t10,7q-4,7 -10,7T2,12z", 1.4), S("M4,4l16,16", 2.4)],
    "lock": [T(rect(5, 10.5, 14, 10, 2.5)), S(rect(5, 10.5, 14, 10, 2.5)), S("M8,10.5V8a4,4 0 0,1 8,0v2.5"), F(circle(12, 15.5, 1.7))],
    "unlock": [T(rect(5, 10.5, 14, 10, 2.5)), S(rect(5, 10.5, 14, 10, 2.5)), S("M8,10.5V7.5a4,4 0 0,1 7.8,-1.2"), F(circle(12, 15.5, 1.7))],
    "invert": [S(circle(12, 12, 8.5)), F("M12,3.5a8.5,8.5 0 0,1 0,17z")],
    "bolt": [T("M13,2L5,13.5h6L10,22l9,-12h-6z"), S("M13,2L5,13.5h6L10,22l9,-12h-6z")],
    "forward": [F("M5,6l9,6 -9,6z"), S("M18,5v14", 2.4)],
    "backward": [F("M19,6l-9,6 9,6z"), S("M6,5v14", 2.4)],
    "both": [F("M10,7L2.5,12l7.5,5zM14,7l7.5,5 -7.5,5z")],
    "q_fast": [F("M7,13h3v7H7z"), T("M11,9h3v11h-3zM15,4h3v16h-3z")],
    "q_normal": [F("M7,13h3v7H7zM11,9h3v11h-3z"), T("M15,4h3v16h-3z")],
    "q_fine": [F("M7,13h3v7H7zM11,9h3v11h-3zM15,4h3v16h-3z")],

    # ---- actions that used to be words ----
    "export": [T(rect(5, 12, 14, 8, 2)), S("M5,12v6a2,2 0 0,0 2,2h10a2,2 0 0,0 2,-2v-6"), S(arrow(12, 15, 12, 4, 4.5), 2.2)],
    "home": [T("M5,11l7,-6.5 7,6.5v8a1,1 0 0,1 -1,1H6a1,1 0 0,1 -1,-1z"),
             S("M3,11.5L12,3.5l9,8M5,10.5V19a1,1 0 0,0 1,1h12a1,1 0 0,0 1,-1v-8.5M10,20v-5h4v5")],
    "beat": [S("M3,10v4M7,6v12M11,3v18M15,8v8M19,5v14", 2.2)],
    "save": [T(rect(4, 4, 16, 16, 3)), S(rect(4, 4, 16, 16, 3)), S("M8,4v5h7V4M8,20v-6h8v6")],
    "style": [S("M4,20L15,9", 2.6), F("M17,2.5l1.1,3.4 3.4,1.1 -3.4,1.1 -1.1,3.4 -1.1,-3.4 -3.4,-1.1 3.4,-1.1z"), F(circle(7, 6, 1.4)), F(circle(19, 16, 1.2))],
    "style_off": [S("M10,4l1.8,5.2L17,11l-5.2,1.8L10,18l-1.8,-5.2L3,11l5.2,-1.8z", 1.6), S("M4,4l16,16", 2.4)],
    "animation": [T(circle(15, 12, 6)), S(circle(15, 12, 6)), S("M2,8h5M2,12h4M2,16h5", 2)],
    "photo_off": [T(PICTURE), S(PICTURE), S(HILLS, 1.4), S("M3,3l18,18", 2.4)],
    "power": [S("M12,3v9M7,6.3a8,8 0 1,0 10,0", 2.2)],
    "group": [S("M10,14a4,4 0 0,0 5.7,0l3,-3a4,4 0 0,0 -5.7,-5.7l-1.5,1.5M14,10a4,4 0 0,0 -5.7,0l-3,3a4,4 0 0,0 5.7,5.7l1.5,-1.5", 2)],
    "ungroup": [S("M13,6.8l1,-1a4,4 0 0,1 5.7,5.7l-2,2M11,17.2l-1,1a4,4 0 0,1 -5.7,-5.7l2,-2M8,3v3M3,8h3M16,21v-3M21,16h-3", 2)],
    "multi": [T(rect(3, 3, 8, 8, 2)), S(rect(3, 3, 8, 8, 2)), S(rect(13, 3, 8, 8, 2)), S(rect(3, 13, 8, 8, 2)), S("M13.5,17l2.5,2.5 5,-5", 2.2)],
    "ratio_fit": [S(rect(3, 3, 18, 18, 3)), F(rect(4, 8, 16, 8))],
    "ratio_fill": [S(rect(3, 3, 18, 18, 3)), F(rect(5.5, 5.5, 13, 13, 1.5))],
    "palette": [T("M12,3a9,9 0 1,0 0,18c1.6,0 2,-1 1.6,-2.2 -0.5,-1.5 0.4,-2.8 2,-2.8H18a3,3 0 0,0 3,-3c0,-5.5 -4,-10 -9,-10z"),
                S("M12,3a9,9 0 1,0 0,18c1.6,0 2,-1 1.6,-2.2 -0.5,-1.5 0.4,-2.8 2,-2.8H18a3,3 0 0,0 3,-3c0,-5.5 -4,-10 -9,-10z"),
                F(circle(7.5, 11.5, 1.4)), F(circle(10, 7.5, 1.4)), F(circle(15, 7.5, 1.4))],
    "blur": [F(circle(12, 12, 3.5)), F(circle(5, 12, 1.7)), F(circle(19, 12, 1.7)), F(circle(12, 5, 1.7)), F(circle(12, 19, 1.7)),
             F(circle(7, 7, 1.1)), F(circle(17, 7, 1.1)), F(circle(7, 17, 1.1)), F(circle(17, 17, 1.1))],
    "gradient": [S(rect(3, 3, 18, 18, 4)), F(rect(6, 6, 4, 12)), T(rect(10, 6, 4, 12)), ("fill", rect(14, 6, 4, 12), 0.12)],
    "fill": [F(circle(12, 12, 8))],
    "outline": [S(circle(12, 12, 8), 2.6)],
    "none": [S(circle(12, 12, 8.5)), S("M6,6l12,12", 2.2)],
    "scan": [S(FRAME), S("M7,12h10", 2.4), S("M8,8.5h8M8,15.5h6", 1.4)],
    "globe": [T(circle(12, 12, 9)), S(circle(12, 12, 9)), S("M3,12h18M12,3c3,3 3,15 0,18M12,3c-3,3 -3,15 0,18", 1.5)],
    "sel_word": [S("M3,5h18M3,19h18", 1.4), T(rect(6.5, 9, 11, 6, 1.5)), S(rect(6.5, 9, 11, 6, 1.5))],
    "sel_line": [S("M3,5h12M3,19h10", 1.4), T(rect(2.5, 9, 19, 6, 1.5)), S(rect(2.5, 9, 19, 6, 1.5))],
    "sel_para": [T(rect(3, 4, 18, 16, 2)), S(rect(3, 4, 18, 16, 2)), S("M7,8.5h10M7,12h10M7,15.5h6", 1.6)],
    "sel_box": [S("M4,8V6a2,2 0 0,1 2,-2h2M11,4h2M16,4h2a2,2 0 0,1 2,2v2M4,11v2M4,16v2a2,2 0 0,0 2,2h2"),
                F("M11,11l10,4 -4.3,1.3 2.6,3.6 -2,1.4 -2.5,-3.7 -2.8,3.2z")],
    "sel_all": [S(FRAME), S("M7,12.5l3.5,3.5L17,8.5", 2.4)],
    "text_off": [S("M6,8V6h12v2M12,6v12M9.5,18h5", 2), S("M4,4l16,16", 2.4)],
    "text_add": [S("M3,8V6h11v2M8.5,6v12M6,18h5", 2), S("M17.5,12v8M13.5,16h8", 2.2)],
    "download": [S(arrow(12, 4, 12, 15, 4.5), 2.2), S("M5,15v3a2,2 0 0,0 2,2h10a2,2 0 0,0 2,-2v-3")],
    "import": [T("M3,7a2,2 0 0,1 2,-2h4l2,2h8a2,2 0 0,1 2,2v8a2,2 0 0,1 -2,2H5a2,2 0 0,1 -2,-2z"),
               S("M3,7a2,2 0 0,1 2,-2h4l2,2h8a2,2 0 0,1 2,2v8a2,2 0 0,1 -2,2H5a2,2 0 0,1 -2,-2z"), S(arrow(12, 17, 12, 10.5, 3))],
    "align_left": [S("M4,6h16M4,10h10M4,14h16M4,18h10", 2)],
    "align_center": [S("M4,6h16M7,10h10M4,14h16M7,18h10", 2)],
    "align_right": [S("M4,6h16M10,10h10M4,14h16M10,18h10", 2)],
    "font": [S("M3,19L8.5,5l5.5,14M5,14h7", 2), S(circle(17.5, 16, 3)), S("M20.5,12.5v6.5", 1.8)],
    "size": [S("M3,9V6h11v3M8.5,6v13M6,19h5", 2), S("M14.5,14v-2h7v2M18,12v7M16.5,19h3", 1.6)],
    "background": [T(rect(3, 6, 18, 12, 3)), ("fill", rect(3, 6, 18, 12, 3), 0.2),
                   S(rect(3, 6, 18, 12, 3)), S("M9,11v-1h6v1M12,10v5", 1.8)],
    "shadow": [T(rect(9, 9, 12, 12, 3)), ("fill", rect(9, 9, 12, 12, 3), 0.4), S(rect(3, 3, 12, 12, 3))],
    # CGI studio
    "cgi_select": [T("M6,4l12,7.5-5.2,1.5 3.2,6.1-2.4,1.2-3.2,-6.1-4.4,3.4z"), S("M6,4l12,7.5-5.2,1.5 3.2,6.1-2.4,1.2-3.2,-6.1-4.4,3.4z", 1.6)],
    "cgi_move": [S(arrow(12, 12, 12, 3.5)), S(arrow(12, 12, 12, 20.5)), S(arrow(12, 12, 3.5, 12)), S(arrow(12, 12, 20.5, 12)), F(circle(12, 12, 1.6))],
    "cgi_scale": [S(rect(3, 8, 13, 13, 2)), S("M14,10L21,3M15,3h6v6", 2.0)],
    "cgi_cube": [T("M12,3l8,4.5v9L12,21l-8,-4.5v-9z"), S("M12,3l8,4.5v9L12,21l-8,-4.5v-9z"), S("M4,7.5l8,4.5 8,-4.5M12,12v9", 1.5)],
    "cgi_sphere": [T(circle(12, 12, 9)), S(circle(12, 12, 9)), S("M3,12a9,3.5 0 1,0 18,0a9,3.5 0 1,0 -18,0", 1.5)],
    "cgi_pyramid": [T("M12,3l8,16H4z"), S("M12,3l8,16H4z"), S("M12,3v16", 1.4)],
    "cgi_plane": [T("M3,15l4,-7h14l-4,7z"), S("M3,15l4,-7h14l-4,7z")],
    "cgi_sun": [T(circle(12, 12, 4)), S(circle(12, 12, 4)), S("M12,2.5v2.5M12,19v2.5M2.5,12H5M19,12h2.5M5.3,5.3l1.8,1.8M16.9,16.9l1.8,1.8M5.3,18.7l1.8,-1.8M16.9,7.1l1.8,-1.8", 1.8)],
    "cgi_light": [T("M9,14a6,6 0 1,1 6,0c-1,1 -1,2 -1,3h-4c0,-1 -1,-2 -1,-3z"), S("M9,14a6,6 0 1,1 6,0c-1,1 -1,2 -1,3h-4c0,-1 -1,-2 -1,-3z"), S("M10,20.5h4", 1.8)],
    "cgi_material": [T(circle(12, 12, 9)), S(circle(12, 12, 9)), F(circle(9, 9, 2.2))],
    "cgi_view_persp": [S("M5,8l7,-3 7,3v8l-7,3-7,-3z"), S("M5,8l7,3 7,-3M12,11v8", 1.4)],
    "cgi_view_top": [S(circle(12, 12, 8)), F(circle(12, 12, 2.4))],
    "cgi_view_front": [T(rect(4, 4, 16, 16, 2)), S(rect(4, 4, 16, 16, 2))],
    "cgi_view_side": [T(rect(8, 3, 8, 18, 2)), S(rect(8, 3, 8, 18, 2))],
    "cgi_grid": [S(rect(3, 3, 18, 18, 2), 1.4), S("M3,9h18M3,15h18M9,3v18M15,3v18", 1.2)],
    "cgi_wire": [S("M12,3l8,4.5v9L12,21l-8,-4.5v-9z", 1.6), S("M4,7.5l8,4.5 8,-4.5M12,12v9", 1.4)],
    "cgi_loop": [S("M19,12a7,7 0 0,1 -12.4,4.5", 2), S("M5,12a7,7 0 0,1 12.4,-4.5", 2), S("M17.5,3.5v4h-4", 2), S("M6.5,20.5v-4h4", 2)],
    "cgi_hierarchy": [S(rect(8, 3, 8, 5, 1.5)), S(rect(3, 16, 7, 5, 1.5)), S(rect(14, 16, 7, 5, 1.5)), S("M12,8v3M6.5,11h11M6.5,11v5M17.5,11v5", 1.6)],
    "cgi_sculpt": [T(circle(12, 12, 9)), S(circle(12, 12, 9)), S("M6,15c2,-4 4,-4 6,0s4,4 6,0", 1.7)],
    "cgi_paint": [T("M12,3c3.5,4.5 6,7.6 6,11a6,6 0 0,1 -12,0c0,-3.4 2.5,-6.5 6,-11z"),
                  S("M12,3c3.5,4.5 6,7.6 6,11a6,6 0 0,1 -12,0c0,-3.4 2.5,-6.5 6,-11z"), F(circle(12, 15, 1.6))],
    "cgi_cylinder": [T("M5,6c0,-2 14,-2 14,0v12c0,2 -14,2 -14,0z"), S("M5,6c0,-2 14,-2 14,0v12c0,2 -14,2 -14,0z"), S("M5,6c0,2 14,2 14,0", 1.4)],
    "cgi_cone": [T("M12,3L19,19C15,20.8 9,20.8 5,19z"), S("M12,3L19,19C15,20.8 9,20.8 5,19z"), S("M5,19c4,-1.8 10,-1.8 14,0", 1.4)],
    "cgi_torus": [S(circle(12, 12, 8.5), 2.6), S(circle(12, 12, 2.5), 1.4)],
    "cgi_rock": [T("M4,16l2,-6 4,-4 5,-1 4,3 1,5 -4,3 -6,1z"), S("M4,16l2,-6 4,-4 5,-1 4,3 1,5 -4,3 -6,1z")],
    "cgi_moon": [F("M15,3a9,9 0 1,0 6,15a7,7 0 1,1 -6,-15z"), S("M15,3a9,9 0 1,0 6,15a7,7 0 1,1 -6,-15z", 1.2)],
    "cgi_water": [S("M3,9c2,-2 4,-2 6,0s4,2 6,0 4,-2 6,0"), S("M3,15c2,-2 4,-2 6,0s4,2 6,0 4,-2 6,0")],
    "cgi_tree": [T(circle(12, 7, 6)), S(circle(12, 7, 6)), S("M12,21v-8M12,13l-5,-4M12,13l5,-4", 1.8)],
    "cgi_torii": [T(rect(3, 4, 18, 3, 1)), S("M3,6h18M5,9h14M7,9v12M17,9v12", 1.8)],
    "cgi_lantern": [T(rect(8, 9, 8, 9, 2)), S(rect(8, 9, 8, 9, 2)), S("M5,9l7,-5 7,5M9,18v3M15,18v3", 1.6)],
    "cgi_smoke": [T(circle(9, 14, 4)), T(circle(15, 11, 5)), S(circle(9, 14, 4)), S(circle(15, 11, 5))],
    "cgi_stop": [F(rect(6, 6, 12, 12, 2))],
    "cgi_onion": [S(circle(12, 12, 8)), S(circle(12, 12, 4.5))],
    "cgi_blend": [S(circle(9, 12, 6)), S(circle(15, 12, 6)), T(circle(9, 12, 6))],
    "cgi_gravity": [S(arrow(12, 3, 12, 15, 3.2)), S("M4.5,19.5h15", 2)],
    "cgi_textures": [S(rect(3, 3, 8, 8, 1.5)), S(rect(13, 3, 8, 8, 1.5)), S(rect(3, 13, 8, 8, 1.5)), S(rect(13, 13, 8, 8, 1.5))],
    "cgi_fire": [T("M12,2.5c3.2,3.6 6,6.4 6,11.2a6,6 0 0,1 -12,0c0,-2.6 1.4,-4.4 3,-6c0,2.2 1,3.4 2.2,4c-0.4,-3.6 0,-6.2 1,-9.2z"), S("M12,2.5c3.2,3.6 6,6.4 6,11.2a6,6 0 0,1 -12,0c0,-2.6 1.4,-4.4 3,-6c0,2.2 1,3.4 2.2,4c-0.4,-3.6 0,-6.2 1,-9.2z", 1.6)],
    "cgi_dead_tree": [S("M12,21v-14M12,13l-5,-4M12,10l5,-5M12,15l4,-2M12,7l-2,-4", 1.8)],
    "cgi_stump": [T("M5,8c0,-1.7 3.1,-3 7,-3s7,1.3 7,3c0,1.7 -3.1,3 -7,3s-7,-1.3 -7,-3z"), S("M5,8v8c0,1.7 3.1,3 7,3s7,-1.3 7,-3v-8M5,8c0,1.7 3.1,3 7,3s7,-1.3 7,-3", 1.6)],
    "cgi_log": [T(rect(3, 8, 18, 8, 4)), S(rect(3, 8, 18, 8, 4), 1.6), S("M7,8v8M17,8v8", 1)],
    "cgi_reeds": [S("M8,21L8,6M12,21L12,3M16,21L16,8", 1.6), T(rect(6.9, 3, 2.2, 4, 1.1)), T(rect(10.9, 1, 2.2, 4, 1.1))],
    "cgi_mushroom": [T("M3.5,12c0,-4.7 3.9,-8 8.5,-8s8.5,3.3 8.5,8z"), S("M3.5,12c0,-4.7 3.9,-8 8.5,-8s8.5,3.3 8.5,8z", 1.4), S("M9.5,12v7h5v-7", 1.6)],
    "cgi_import_file": [S("M14,3H6v18h12V7z", 1.6), S("M12,10v6M9.5,13.5L12,16l2.5,-2.5", 1.6)],
    "cgi_scan_model": [S("M3,7.5A1.5,1.5 0 0 1 4.5,6h2.8l1.7,-2.5h7l1.7,2.5h2.8A1.5,1.5 0 0 1 21,7.5v11A1.5,1.5 0 0 1 19.5,20h-15A1.5,1.5 0 0 1 3,18.5z", 1.6), S("M9,13a3,3 0 1,0 6,0a3,3 0 1,0 -6,0", 1.6)],
    "cgi_scan_shoot": [T("M12,9.5a3.5,3.5 0 1,0 0.01,0z"), S("M3,7.5A1.5,1.5 0 0 1 4.5,6h2.8l1.7,-2.5h7l1.7,2.5h2.8A1.5,1.5 0 0 1 21,7.5v11A1.5,1.5 0 0 1 19.5,20h-15A1.5,1.5 0 0 1 3,18.5z", 1.6)],
    "cgi_path": [S("M4,18c3,-8 6,4 9,-4s4,-6 7,-8", 1.8), F(circle(4, 18, 1.6)), F(circle(20, 6, 1.6))],
}


def xml(layers):
    paths = []
    for kind, d, extra in layers:
        if kind == "stroke":
            paths.append(f'    <path android:fillColor="#00000000" android:strokeColor="{COLOR}" android:strokeWidth="{extra}"\n'
                         f'        android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="{d}" />')
        else:
            alpha = "" if extra == 1.0 else f' android:fillAlpha="{extra}"'
            paths.append(f'    <path android:fillColor="{COLOR}"{alpha} android:pathData="{d}" />')
    return ('<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
            + "\n".join(paths) + "\n</vector>\n")


def svg(layers, size, color):
    body = []
    for kind, d, extra in layers:
        if kind == "stroke":
            body.append(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{extra}" stroke-linecap="round" stroke-linejoin="round"/>')
        else:
            body.append(f'<path d="{d}" fill="{color}" fill-opacity="{extra}"/>')
    return f'<svg width="{size}" height="{size}" viewBox="0 0 24 24">{"".join(body)}</svg>'


# The launcher icon keeps its own colours: a dark tile, a violet-to-red ring and a white play mark.
LAUNCHER = '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#07050B" android:pathData="M24,4h60a20,20 0,0 1,20 20v60a20,20 0,0 1,-20 20H24A20,20 0,0 1,4 84V24A20,20 0,0 1,24 4z" />
    <path android:fillColor="#8E5CFF" android:fillAlpha="0.3" android:pathData="M54,20a34,34 0,1 1,-0.1 0z" />
    <path android:fillColor="#00000000" android:strokeColor="#8E5CFF" android:strokeWidth="6" android:strokeLineCap="round" android:pathData="M54,20a34,34 0,0 0,0 68" />
    <path android:fillColor="#00000000" android:strokeColor="#FF3B5C" android:strokeWidth="6" android:strokeLineCap="round" android:pathData="M54,20a34,34 0,0 1,0 68" />
    <path android:fillColor="#FFFFFF" android:pathData="M45,39.5a3,3 0,0 1,4.5 -2.6l21,14.5a3,3 0,0 1,0 5l-21,14.5a3,3 0,0 1,-4.5 -2.6z" />
</vector>
'''


def main():
    os.makedirs(OUT, exist_ok=True)
    for name, layers in ICONS.items():
        with open(os.path.join(OUT, f"ic_{name}.xml"), "w") as f:
            f.write(xml(layers))
    with open(os.path.join(OUT, "ic_launcher.xml"), "w") as f:
        f.write(LAUNCHER)
    if "--sheet" in sys.argv:
        cells = "".join(
            f'<div class="c"><div class="t">{svg(l, 40, "#C9A6FF")}</div><div class="s">{svg(l, 24, "#FFFFFF")}</div><span>{n}</span></div>'
            for n, l in ICONS.items())
        with open(sys.argv[sys.argv.index("--sheet") + 1], "w") as f:
            f.write("<body style='margin:0;background:#07050B;color:#9D93B5;font:11px sans-serif;width:880px'>"
                    "<style>.c{display:inline-block;width:80px;margin:4px;text-align:center}.t{background:#1C1428;border-radius:12px;padding:8px}.s{padding:3px}</style>"
                    + cells + "</body>")
    print(len(ICONS), "icons")


if __name__ == "__main__":
    main()
