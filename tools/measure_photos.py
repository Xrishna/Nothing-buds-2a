#!/usr/bin/env python3
"""
Photogrammetry measurement & camera-tilt rectification script for CMF Buds 2a (Dark Grey).
Uses the Indian ₹10 bimetallic coin (exact ISO/RBI diameter = 27.0 mm) to detect camera tilt
via circularity (cos θ = minor/major), rectifies each image so the coin is circular (1.000),
and cross-checks scale against the DOMS 15 cm ruler (150 mm span + 1 mm tick pitch).

Saves annotated visual verification PNGs to .scratch_refs/measurements/ and prints JSON report.
Run with: /usr/bin/python3 tools/measure_photos.py
"""
import json
import math
import os
import sys
import cv2
import numpy as np

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PHOTOS_DIR = os.path.join(REPO_ROOT, ".scratch_refs", "photos", "Nothing 2a")
OUT_DIR = os.path.join(REPO_ROOT, ".scratch_refs", "measurements")
os.makedirs(OUT_DIR, exist_ok=True)

COIN_DIAMETER_MM = 27.0  # Indian ₹10 bimetallic coin exact outer diameter
RULER_SPAN_MM = 150.0    # 0 to 15 cm DOMS ruler

KEY_PHOTOS = [
    "IMG_20261227_203603.jpg",  # closed top + buds flat on paper
    "IMG_20261227_203620.jpg",  # lanyard double-hole side
    "IMG_20261227_203627.jpg",  # closed bottom
    "IMG_20261227_203634.jpg",  # USB-C + pairing button side
    "IMG_20261227_203642.jpg",  # front LED side
    "IMG_20261227_203648.jpg",  # rear hinge + dial corner
    "IMG_20261227_203711.jpg",  # open top-down interior
    "IMG_20261227_203746.jpg",  # open with buds docked
]


def detect_coin_ellipse(img_bgr):
    """Detect Indian ₹10 brass outer ring in right half of image and fit sub-pixel ellipse."""
    h, w = img_bgr.shape[:2]
    roi_x0 = int(w * 0.65)
    roi_y0 = int(h * 0.35)
    roi = img_bgr[roi_y0:, roi_x0:]

    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    # Brass/bronze outer ring has distinct warm hue & moderate-to-high saturation vs white paper
    mask = cv2.inRange(hsv, np.array([8, 45, 30]), np.array([45, 255, 210]))
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (9, 9))
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, kernel, iterations=2)
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, kernel, iterations=1)

    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    if not contours:
        return None
    best = max(contours, key=cv2.contourArea)
    area = cv2.contourArea(best)
    if area < 5000:
        return None

    # Fill outer hull slightly to avoid any tiny rim chip / shadow bite
    hull = cv2.convexHull(best)
    # Actually use direct contour points filtered to outer edge of hull for tight fit
    ellipse = cv2.fitEllipse(best)
    (cx, cy), (d1, d2), angle_deg = ellipse
    cx += roi_x0
    cy += roi_y0
    if d1 >= d2:
        major, minor, maj_angle = d1, d2, angle_deg
    else:
        major, minor, maj_angle = d2, d1, (angle_deg + 90.0) % 180.0

    # Refine ellipse using Sobel edge points around the detected ring in grayscale
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    # Radial sampling in 72 directions to find sharpest outer coin-to-paper edge
    angles = np.linspace(0, 2 * np.pi, 72, endpoint=False)
    phi = math.radians(maj_angle)
    pts = []
    for a in angles:
        # Approximate ellipse point
        ex = 0.5 * major * math.cos(a)
        ey = 0.5 * minor * math.sin(a)
        # cv2.fitEllipse angle is axis direction for d1, mapped carefully:
        # Just use the polygon contour distance transform around center!
        px = cx + ex * math.cos(phi) - ey * math.sin(phi)
        py = cy + ex * math.sin(phi) + ey * math.cos(phi)
        # Sample radial profile from 0.90 to 1.10 of radius
        best_r = 1.0
        best_g = -1.0
        dx, dy = px - cx, py - cy
        for t in np.linspace(0.90, 1.10, 41):
            sx, sy = int(round(cx + dx * t)), int(round(cy + dy * t))
            sx2, sy2 = int(round(cx + dx * (t + 0.015))), int(round(cy + dy * (t + 0.015)))
            sx0, sy0 = int(round(cx + dx * (t - 0.015))), int(round(cy + dy * (t - 0.015)))
            if 0 <= sx0 < w and 0 <= sy0 < h and 0 <= sx2 < w and 0 <= sy2 < h:
                # Paper is bright outside, coin is darker inside -> positive radial gradient
                grad = float(gray[sy2, sx2]) - float(gray[sy0, sx0])
                if grad > best_g:
                    best_g = grad
                    best_r = t
        if best_g > 15.0:
            pts.append([cx + dx * best_r, cy + dy * best_r])

    if len(pts) >= 36:
        pts_arr = np.array(pts, dtype=np.float32)
        # Reject outliers via median distance ratio
        ellipse_ref = cv2.fitEllipse(pts_arr)
        (cx, cy), (d1, d2), angle_deg = ellipse_ref
        if d1 >= d2:
            major, minor, maj_angle = d1, d2, angle_deg
        else:
            major, minor, maj_angle = d2, d1, (angle_deg + 90.0) % 180.0

    # Wait: OpenCV fitEllipse reports angle of the FIRST axis in (width, height) rotated by angle clockwise
    # Double check circularity ratio and tilt angle
    ratio = minor / major if major > 0 else 1.0
    tilt_deg = math.degrees(math.acos(min(1.0, max(0.0, ratio))))
    return {
        "cx": float(cx),
        "cy": float(cy),
        "major_px": float(major),
        "minor_px": float(minor),
        "major_angle_deg": float(maj_angle),
        "raw_ellipse": ((float(cx), float(cy)), (float(d1), float(d2)), float(angle_deg)),
        "circularity_ratio": float(ratio),
        "camera_tilt_deg": float(tilt_deg),
        "px_per_mm_coin": float(major / COIN_DIAMETER_MM),
    }


def make_rectify_matrix(coin, w, h):
    """Affine warp centered on image that stretches the coin's minor axis to match its major axis."""
    (cx, cy), (d1, d2), angle_deg = coin["raw_ellipse"]
    # In OpenCV rotated rect: axis1 (length d1) is along (cos(ang), sin(ang)), axis2 (length d2) is orthogonal.
    ang = math.radians(angle_deg)
    if d1 >= d2:
        # Stretch along axis2 (ang + 90 deg)
        s_ang = ang + math.pi * 0.5
        stretch = d1 / d2
    else:
        # Stretch along axis1 (ang)
        s_ang = ang
        stretch = d2 / d1

    # Limit crazy stretch just in case
    stretch = min(stretch, 1.35)
    c, s = math.cos(-s_ang), math.sin(-s_ang)
    R = np.array([[c, -s], [s, c]], dtype=np.float64)
    S = np.array([[stretch, 0.0], [0.0, 1.0]], dtype=np.float64)
    R_inv = R.T
    A = R_inv @ S @ R
    center = np.array([w * 0.5, h * 0.5], dtype=np.float64)
    t = center - A @ center
    M = np.hstack([A, t.reshape(2, 1)])
    return M


def measure_ruler_scale(gray_rect):
    """
    Find DOMS ruler mm tick scale along the left strip (x in 0..28% of image).
    Returns px_per_mm from 0..150 mm span AND FFT/autocorrelation of 1 mm ticks!
    """
    h, w = gray_rect.shape[:2]
    # Ruler right-side mm scale sits vertically near x = 15%..30% of image
    # Find the column band with the highest density of fine dark horizontal tick marks
    x0, x1 = int(w * 0.05), int(w * 0.30)
    y0, y1 = int(h * 0.12), int(h * 0.94)
    strip = gray_rect[y0:y1, x0:x1]

    # Enhance dark thin horizontal lines (ticks) using black-hat morphology with vertical kernel
    kern_bh = cv2.getStructuringElement(cv2.MORPH_RECT, (1, 13))
    bh = cv2.morphologyEx(strip, cv2.MORPH_BLACKHAT, kern_bh)

    # Vertical profile energy per column to locate the exact mm-tick column
    # Ticks span ~35-55 px wide horizontally and repeat ~150 times vertically
    col_energy = np.mean(bh > 35, axis=0)
    # Smooth slightly
    col_smooth = np.convolve(col_energy, np.ones(11) / 11.0, mode="same")
    # Pick right-most strong peak (mm ticks on right edge of ruler are closest to the case!)
    thresh = np.max(col_smooth) * 0.45
    strong_cols = np.where(col_smooth > thresh)[0]
    if len(strong_cols) < 10:
        return None
    # Group contiguous column segments
    breaks = np.where(np.diff(strong_cols) > 15)[0] + 1
    groups = np.split(strong_cols, breaks)
    # Rightmost substantial group (at least 12 px wide)
    valid_groups = [g for g in groups if len(g) >= 12]
    if not valid_groups:
        valid_groups = groups
    tick_group = valid_groups[-1]
    tx0, tx1 = int(tick_group[0]), int(tick_group[-1])

    # Extract 1D signal along Y averaged across the tick band (use left-ish narrow slice for crispest 1mm ticks!)
    # Use the full band median-or-mean; actually narrow to 15px inside the tick strip to avoid digits
    mid_w = max(8, (tx1 - tx0) // 2)
    band = bh[:, max(0, tx1 - mid_w):tx1]
    sig = np.mean(band, axis=1).astype(np.float64)

    # Find active vertical range (0 cm to 15 cm ticks)
    active_thresh = max(12.0, np.percentile(sig, 85) * 0.30)
    active = np.where(sig > active_thresh)[0]
    if len(active) < 50:
        return None
    # Trim isolated noise ticks at far top/bottom (keep largest contiguous span allowing small gaps)
    # Find peaks first
    from scipy.signal import find_peaks
    min_dist = max(6, int(h * 0.003))
    peaks, props = find_peaks(sig, height=active_thresh, distance=min_dist, prominence=10.0)
    if len(peaks) < 30:
        return None

    # Use autocorrelation on centered signal in the dense peak region to get exact 1 mm period
    p0, p1 = int(peaks[0]), int(peaks[-1])
    sub_sig = sig[p0:p1 + 1] - np.mean(sig[p0:p1 + 1])
    # Rough 1mm pitch in px from peak diffs median
    diffs = np.diff(peaks)
    rough_mm = float(np.median(diffs))
    # Restrict peaks that belong to the ruler (contiguous within 1.4x rough_mm or integer multiple)
    # Actually autocorrelation of sub_sig at lag ~ 10*rough_mm (1 cm) and 50*rough_mm (5 cm) is super accurate!
    ac = np.correlate(sub_sig, sub_sig, mode="full")[len(sub_sig) - 1:]
    # Find 1 cm peak near 10 * rough_mm
    lag_1cm_lo = int(round(rough_mm * 8.5))
    lag_1cm_hi = int(round(rough_mm * 11.5))
    lag_1cm = lag_1cm_lo + int(np.argmax(ac[lag_1cm_lo:lag_1cm_hi])) if lag_1cm_hi < len(ac) else int(round(rough_mm * 10))
    # Refine 10 cm (100 mm) peak!
    lag_10cm_lo = int(round(lag_1cm * 9.6))
    lag_10cm_hi = min(len(ac) - 1, int(round(lag_1cm * 10.4)))
    if lag_10cm_hi > lag_10cm_lo:
        lag_10cm = lag_10cm_lo + int(np.argmax(ac[lag_10cm_lo:lag_10cm_hi]))
        px_per_mm_ac10 = lag_10cm / 100.0
    else:
        px_per_mm_ac10 = lag_1cm / 10.0

    # Also refine with exact 10x cm ticks span using parabolic peak around lag_1cm
    def refine_lag(arr, idx):
        if 1 <= idx < len(arr) - 1:
            a, b, c = arr[idx - 1], arr[idx], arr[idx + 1]
            denom = (a - 2 * b + c)
            if abs(denom) > 1e-6:
                return idx + 0.5 * (a - c) / denom
        return float(idx)

    cm1_ref = refine_lag(ac, lag_1cm)
    # Find 15 cm peak if available
    lag_15cm_lo = int(round(cm1_ref * 14.5))
    lag_15cm_hi = min(len(ac) - 1, int(round(cm1_ref * 15.5)))
    cm15_px = None
    if lag_15cm_hi > lag_15cm_lo:
        lag_15cm = lag_15cm_lo + int(np.argmax(ac[lag_15cm_lo:lag_15cm_hi]))
        cm15_px = refine_lag(ac, lag_15cm)

    # Check 0..150 mm actual tick endpoints
    span_px = float(peaks[-1] - peaks[0])
    # Measure peak positions of 1 cm major ticks (highest peaks)
    # Count how many 1 mm steps span_px corresponds to
    est_mm_span = span_px / (cm1_ref / 10.0)
    # Direct 1 mm pitch from median peak spacing
    px_per_mm_span_150 = span_px / 150.0 if 145 <= est_mm_span <= 156 else None

    return {
        "band_x_px": [int(x0 + tx1 - mid_w), int(x0 + tx1)],
        "y_range_px": [int(y0 + p0), int(y0 + p1)],
        "num_peaks": int(len(peaks)),
        "span_px": float(span_px),
        "est_mm_span": float(est_mm_span),
        "rough_median_diff_px": rough_mm,
        "px_per_mm_ac_1cm": float(cm1_ref / 10.0),
        "px_per_mm_ac_10cm": float(px_per_mm_ac10),
        "px_per_mm_span_150": float(px_per_mm_span_150) if px_per_mm_span_150 else None,
        "tick_ys": [int(y0 + pk) for pk in peaks],
    }


def segment_dark_objects(img_rect, x_frac=(0.30, 0.80), y_frac=(0.15, 0.96)):
    """Segment dark case and earbuds on white paper inside ROI."""
    h, w = img_rect.shape[:2]
    gray = cv2.cvtColor(img_rect, cv2.COLOR_BGR2GRAY)
    x0, x1 = int(w * x_frac[0]), int(w * x_frac[1])
    y0, y1 = int(h * y_frac[0]), int(h * y_frac[1])
    roi = gray[y0:y1, x0:x1]

    # Paper is bright (> ~155), objects (dark grey / black) are < ~115; shadows are ~125-170!
    # Use tight threshold + morph close to exclude soft grey cast shadows while keeping dark charcoal shell
    _, mask = cv2.threshold(roi, 95, 255, cv2.THRESH_BINARY_INV)
    kern = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5))
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, kern, iterations=1)
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, kern, iterations=2)

    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    objs = []
    for c in contours:
        area = cv2.contourArea(c)
        if area < 4000:
            continue
        c_shift = c + np.array([[[x0, y0]]], dtype=np.int32)
        x, y, bw, bh = cv2.boundingRect(c_shift)
        rect = cv2.minAreaRect(c_shift)
        (rcx, rcy), (rw, rh), rang = rect
        objs.append({
            "contour": c_shift,
            "area_px": float(area),
            "bbox": [int(x), int(y), int(bw), int(bh)],
            "min_area_rect": {
                "cx": float(rcx), "cy": float(rcy),
                "w_px": float(rw), "h_px": float(rh),
                "angle_deg": float(rang),
            },
        })
    objs.sort(key=lambda o: o["area_px"], reverse=True)
    return objs


def annotate_image(img_rect, coin_rect, ruler, objs, scale, fname):
    vis = img_rect.copy()
    # Draw coin circle in green
    if coin_rect:
        cv2.ellipse(vis, coin_rect["raw_ellipse"], (0, 255, 0), 3)
        cx, cy = int(coin_rect["cx"]), int(coin_rect["cy"])
        cv2.drawMarker(vis, (cx, cy), (0, 255, 0), cv2.MARKER_CROSS, 30, 3)
        cv2.putText(vis, f"COIN {coin_rect['major_px']:.1f}x{coin_rect['minor_px']:.1f}px (ratio {coin_rect['circularity_ratio']:.4f})",
                    (max(20, cx - 280), max(40, cy - int(coin_rect["major_px"] * 0.55) - 18)),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.9, (0, 200, 0), 3)
    # Draw ruler tick band in cyan
    if ruler:
        bx0, bx1 = ruler["band_x_px"]
        ry0, ry1 = ruler["y_range_px"]
        cv2.rectangle(vis, (bx0, ry0), (bx1, ry1), (255, 220, 0), 3)
        cv2.putText(vis, f"RULER {ruler['est_mm_span']:.1f}mm ({ruler['px_per_mm_ac_10cm']:.3f} px/mm)",
                    (bx0 + 18, max(50, ry0 - 15)), cv2.FONT_HERSHEY_SIMPLEX, 0.9, (255, 200, 0), 3)
    # Draw segmented objects in red/magenta with mm dimensions
    colors = [(0, 0, 255), (255, 0, 255), (0, 140, 255), (255, 100, 0)]
    for i, o in enumerate(objs[:4]):
        col = colors[i % len(colors)]
        cv2.drawContours(vis, [o["contour"]], -1, col, 2)
        box = cv2.boxPoints(((o["min_area_rect"]["cx"], o["min_area_rect"]["cy"]),
                             (o["min_area_rect"]["w_px"], o["min_area_rect"]["h_px"]),
                             o["min_area_rect"]["angle_deg"]))
        cv2.polylines(vis, [np.int32(box)], True, col, 3)
        wmm = o["min_area_rect"]["w_px"] / scale
        hmm = o["min_area_rect"]["h_px"] / scale
        cx, cy = int(o["min_area_rect"]["cx"]), int(o["min_area_rect"]["cy"])
        cv2.putText(vis, f"#{i}: {wmm:.2f}x{hmm:.2f}mm", (max(10, cx - 150), max(40, o["bbox"][1] - 12)),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.95, col, 3)

    # Save downscaled preview (1280px max) for fast visual QA
    h, w = vis.shape[:2]
    s = min(1.0, 1280.0 / max(w, h))
    vis_s = cv2.resize(vis, (int(w * s), int(h * s)), interpolation=cv2.INTER_AREA)
    cv2.imwrite(os.path.join(OUT_DIR, f"meas_{fname}"), vis_s, [cv2.IMWRITE_JPEG_QUALITY, 90])


def main():
    report = {}
    for fname in KEY_PHOTOS:
        path = os.path.join(PHOTOS_DIR, fname)
        img = cv2.imread(path)
        if img is None:
            print(f"MISSING: {fname}")
            continue
        h, w = img.shape[:2]
        coin_raw = detect_coin_ellipse(img)
        if coin_raw is None:
            print(f"NO COIN: {fname}")
            continue

        # Rectify camera tilt so coin becomes circular
        M = make_rectify_matrix(coin_raw, w, h)
        img_rect = cv2.warpAffine(img, M, (w, h), flags=cv2.INTER_CUBIC, borderValue=(255, 255, 255))
        coin_rect = detect_coin_ellipse(img_rect)
        gray_rect = cv2.cvtColor(img_rect, cv2.COLOR_BGR2GRAY)
        ruler = measure_ruler_scale(gray_rect)

        scale_coin = coin_rect["px_per_mm_coin"] if coin_rect else coin_raw["px_per_mm_coin"]
        scale_ruler = ruler["px_per_mm_ac_10cm"] if ruler else None
        # Compare ruler vs coin residual error (%)
        err_pct = ((scale_coin - scale_ruler) / scale_ruler * 100.0) if scale_ruler else None
        # Use ruler scale as primary table-plane ground truth if found within plausible range, else coin
        scale_use = scale_ruler if (scale_ruler and abs(err_pct) < 10.0) else scale_coin

        objs = segment_dark_objects(img_rect)
        annotate_image(img_rect, coin_rect, ruler, objs, scale_use, fname)

        obj_summary = []
        for i, o in enumerate(objs[:4]):
            mr = o["min_area_rect"]
            x, y, bw, bh = o["bbox"]
            dims = sorted([mr["w_px"] / scale_use, mr["h_px"] / scale_use], reverse=True)
            obj_summary.append({
                "idx": i,
                "major_mm": round(dims[0], 2),
                "minor_mm": round(dims[1], 2),
                "bbox_mm": [round(bw / scale_use, 2), round(bh / scale_use, 2)],
                "area_mm2": round(o["area_px"] / (scale_use ** 2), 1),
                "angle_deg": round(mr["angle_deg"], 1),
                "bbox_px": o["bbox"],
            })

        report[fname] = {
            "resolution": [w, h],
            "coin_raw": {k: round(v, 4) for k, v in coin_raw.items() if isinstance(v, float)},
            "coin_rect": {k: round(v, 4) for k, v in coin_rect.items() if isinstance(v, float)} if coin_rect else None,
            "ruler": {k: (round(v, 4) if isinstance(v, float) else v) for k, v in ruler.items() if k != "tick_ys"} if ruler else None,
            "coin_vs_ruler_diff_pct": round(err_pct, 2) if err_pct is not None else None,
            "scale_used_px_per_mm": round(scale_use, 4),
            "objects": obj_summary,
        }
        print(f"=== {fname} ({w}x{h}) ===")
        print(f"  Coin raw: {coin_raw['major_px']:.1f} x {coin_raw['minor_px']:.1f} px | ratio={coin_raw['circularity_ratio']:.4f} | tilt={coin_raw['camera_tilt_deg']:.2f} deg | scale_coin={coin_raw['px_per_mm_coin']:.4f} px/mm")
        if coin_rect:
            print(f"  Coin rect: {coin_rect['major_px']:.1f} x {coin_rect['minor_px']:.1f} px | ratio={coin_rect['circularity_ratio']:.4f} | scale_coin_rect={coin_rect['px_per_mm_coin']:.4f} px/mm")
        if ruler:
            print(f"  Ruler: span={ruler['span_px']:.1f}px (~{ruler['est_mm_span']:.1f}mm) | ac_1cm={ruler['px_per_mm_ac_1cm']:.4f} | ac_10cm={ruler['px_per_mm_ac_10cm']:.4f} px/mm | diff={err_pct:+.2f}%")
        for osum in obj_summary:
            print(f"  Obj #{osum['idx']}: {osum['major_mm']} x {osum['minor_mm']} mm (bbox {osum['bbox_mm'][0]}x{osum['bbox_mm'][1]} mm, angle {osum['angle_deg']}°)")

        # Save rectified high-res photo for detailed feature crops later
        cv2.imwrite(os.path.join(OUT_DIR, f"rect_{fname}"), img_rect, [cv2.IMWRITE_JPEG_QUALITY, 94])

    with open(os.path.join(OUT_DIR, "report.json"), "w") as f:
        json.dump(report, f, indent=2)
    print(f"\nSaved report + annotated images to {OUT_DIR}")


if __name__ == "__main__":
    main()
