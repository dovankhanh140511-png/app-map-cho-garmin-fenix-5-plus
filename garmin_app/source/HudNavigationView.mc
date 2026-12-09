import Toybox.Attention;
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.WatchUi;

class HudNavigationView extends WatchUi.View {
    // Telemetry state
    hidden var mManeuver as Number = 0;
    hidden var mPrevManeuver as Number = 0;
    hidden var mDistMeters as Number = 150;
    hidden var mLastDistMeters as Number = 9999;
    hidden var mDistText as String = "150m";
    hidden var mStreet as String = "Ready";
    hidden var mSpeed as Number = 0;
    hidden var mSpeedUnit as Number = 0;
    hidden var mProgress as Number = 0;

    // Display settings synced from Android Watch Studio
    hidden var mHudStyle as Number = 0;
    hidden var mColorTheme as Number = 0;
    hidden var mTextPreset as Number = 0;
    hidden var mShowMap as Number = 1;
    hidden var mShowSpeed as Number = 1;
    hidden var mVibLevel as Number = 2;
    hidden var mVibFar as Number = 100;
    hidden var mVibNear as Number = 30;
    hidden var mZoomRadius as Number = 200;

    // Flat vector segments [x1, y1, x2, y2, ...] (up to 18 segments = 72 ints)
    hidden var mRoads as Array<Number>? = null;
    hidden var mPrevRoads as Array<Number>? = null;
    hidden var mInterpRoads as Array<Number>;
    hidden var mInterpLen as Number = 0;

    // Lightweight frame-interpolation timer (~11 FPS between 1s BLE packets)
    hidden var mAnimTimer as Timer.Timer?;
    hidden var mAnimStep as Number = 9;
    hidden var mAnimMaxSteps as Number = 9;
    hidden var mArrowPopStep as Number = 4;

    // Vibration hysteresis flags
    hidden var mVibratedFar as Boolean = false;
    hidden var mVibratedNear as Boolean = false;

    // Pre-allocated vehicle chevron & headlight cone polygons to minimize GC in onUpdate
    hidden var mCarPoly;
    hidden var mCarPoly90;
    hidden var mBeamPoly;

    function initialize() {
        View.initialize();
        mCarPoly = [ [120, 152], [130, 174], [120, 168], [110, 174] ];
        mCarPoly90 = [ [88, 120], [66, 130], [72, 120], [66, 110] ];
        mBeamPoly = [ [120, 160], [104, 130], [136, 130] ];

        mInterpRoads = [] as Array<Number>;
        for (var k = 0; k < 72; k += 1) {
            mInterpRoads.add(0);
        }
    }

    function onHide() as Void {
        stopAnimTimer();
    }

    function updateFromPhone(data as Dictionary) as Void {
        var oldRoads = mRoads;
        var v = null;
        v = data["m"]; if (v instanceof Number) { mManeuver = v; }
        v = data["d"]; if (v instanceof Number) { mDistMeters = v; }
        v = data["dt"]; if (v instanceof String) { mDistText = v; }
        v = data["st"]; if (v instanceof String) { mStreet = v; }
        v = data["sp"]; if (v instanceof Number) { mSpeed = v; }
        v = data["su"]; if (v instanceof Number) { mSpeedUnit = v; }
        v = data["pr"]; if (v instanceof Number) { mProgress = v; }
        v = data["hs"]; if (v instanceof Number) { mHudStyle = v; }
        v = data["ct"]; if (v instanceof Number) { mColorTheme = v; }
        v = data["tp"]; if (v instanceof Number) { mTextPreset = v; }
        v = data["sm"]; if (v instanceof Number) { mShowMap = v; }
        v = data["ss"]; if (v instanceof Number) { mShowSpeed = v; }
        v = data["vl"]; if (v instanceof Number) { mVibLevel = v; }
        v = data["vf"]; if (v instanceof Number) { mVibFar = v; }
        v = data["vn"]; if (v instanceof Number) { mVibNear = v; }
        v = data["zm"]; if (v instanceof Number) { mZoomRadius = v; }
        v = data["rd"]; if (v instanceof Array) { mRoads = v as Array<Number>; }

        if (mManeuver != mPrevManeuver) {
            mPrevManeuver = mManeuver;
            mArrowPopStep = 0;
        }

        var nextRoads = mRoads;
        var shouldAnimateMap = (mSpeed > 3 && mShowMap == 1 && mHudStyle != 2 && oldRoads != null && nextRoads != null);
        if (shouldAnimateMap && oldRoads != null && nextRoads != null) {
            mPrevRoads = oldRoads;
            mAnimStep = 1;
            rebuildInterpRoads();
            startAnimTimer();
        } else {
            mPrevRoads = nextRoads;
            mAnimStep = mAnimMaxSteps;
            copyTargetToInterp();
            if (mArrowPopStep < 4) {
                startAnimTimer();
            } else {
                stopAnimTimer();
            }
        }

        checkTurnVibration();
        WatchUi.requestUpdate();
    }

    function onAnimTick() as Void {
        var needsMore = false;
        if (mAnimStep < mAnimMaxSteps) {
            mAnimStep += 1;
            rebuildInterpRoads();
            needsMore = true;
        }
        if (mArrowPopStep < 4) {
            mArrowPopStep += 1;
            needsMore = true;
        }
        WatchUi.requestUpdate();
        if (!needsMore) {
            stopAnimTimer();
        }
    }

    hidden function startAnimTimer() as Void {
        if (mAnimTimer == null) {
            var t = new Timer.Timer();
            mAnimTimer = t;
            t.start(method(:onAnimTick), 90, true);
        }
    }

    hidden function stopAnimTimer() as Void {
        var t = mAnimTimer;
        if (t != null) {
            t.stop();
            mAnimTimer = null;
        }
    }

    hidden function copyTargetToInterp() as Void {
        var roads = mRoads;
        if (roads == null) {
            mInterpLen = 0;
            return;
        }
        var n = roads.size();
        if (n > 72) { n = 72; }
        for (var i = 0; i < n; i += 1) {
            mInterpRoads[i] = roads[i];
        }
        mInterpLen = n;
    }

    hidden function rebuildInterpRoads() as Void {
        var target = mRoads;
        var prev = mPrevRoads;
        if (target == null) {
            mInterpLen = 0;
            return;
        }
        var tn = target.size();
        if (tn > 72) { tn = 72; }
        if (prev == null || prev.size() != tn || mAnimStep >= mAnimMaxSteps) {
            copyTargetToInterp();
            return;
        }

        var step = mAnimStep;
        var maxSteps = mAnimMaxSteps;
        var i = 0;
        while (i + 3 < tn) {
            var px1 = prev[i];
            var py1 = prev[i + 1];
            var px2 = prev[i + 2];
            var py2 = prev[i + 3];

            var tx1 = target[i];
            var ty1 = target[i + 1];
            var tx2 = target[i + 2];
            var ty2 = target[i + 3];

            var dx = tx1 - px1; if (dx < 0) { dx = -dx; }
            var dy = ty1 - py1; if (dy < 0) { dy = -dy; }

            // Guard against cross-screen warping if segment indices changed
            if (dx < 45 && dy < 45) {
                mInterpRoads[i] = px1 + ((tx1 - px1) * step) / maxSteps;
                mInterpRoads[i + 1] = py1 + ((ty1 - py1) * step) / maxSteps;
                mInterpRoads[i + 2] = px2 + ((tx2 - px2) * step) / maxSteps;
                mInterpRoads[i + 3] = py2 + ((ty2 - py2) * step) / maxSteps;
            } else {
                mInterpRoads[i] = tx1;
                mInterpRoads[i + 1] = ty1;
                mInterpRoads[i + 2] = tx2;
                mInterpRoads[i + 3] = ty2;
            }
            i += 4;
        }
        mInterpLen = i;
    }

    function onPingReceived() as Void {
        mStreet = "BLE PING OK";
        mArrowPopStep = 0;
        startAnimTimer();
        if (mVibLevel > 0 && (Attention has :vibrate)) {
            Attention.vibrate([
                new Attention.VibeProfile(70, 140)
            ]);
        }
        WatchUi.requestUpdate();
    }

    function cycleHudStyleLocal() as Void {
        mHudStyle = (mHudStyle + 1) % 4;
        WatchUi.requestUpdate();
    }

    hidden function checkTurnVibration() as Void {
        if (mDistMeters > mLastDistMeters + 35) {
            mVibratedFar = false;
            mVibratedNear = false;
        }
        mLastDistMeters = mDistMeters;

        if (mVibLevel <= 0 || !(Attention has :vibrate)) {
            return;
        }

        var duty = (mVibLevel == 2) ? 100 : 50;
        if (mDistMeters <= mVibNear && mDistMeters > 0 && !mVibratedNear) {
            mVibratedNear = true;
            mVibratedFar = true;
            Attention.vibrate([
                new Attention.VibeProfile(duty, 220),
                new Attention.VibeProfile(0, 90),
                new Attention.VibeProfile(duty, 220)
            ]);
        } else if (mDistMeters <= mVibFar && mDistMeters > mVibNear && !mVibratedFar) {
            mVibratedFar = true;
            Attention.vibrate([
                new Attention.VibeProfile(duty, 180)
            ]);
        }
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        var bgColor = Graphics.COLOR_BLACK;
        var roadColor = Graphics.COLOR_DK_GRAY;
        var arrowColor = Graphics.COLOR_YELLOW;
        var textColor = Graphics.COLOR_WHITE;
        var mutedColor = Graphics.COLOR_LT_GRAY;
        var accentColor = Graphics.COLOR_BLUE;
        var beamColor = 0x004466;

        if (mColorTheme == 1) {
            bgColor = Graphics.COLOR_WHITE;
            roadColor = Graphics.COLOR_LT_GRAY;
            arrowColor = Graphics.COLOR_BLACK;
            textColor = Graphics.COLOR_BLACK;
            mutedColor = Graphics.COLOR_DK_GRAY;
            accentColor = Graphics.COLOR_BLUE;
            beamColor = 0xCBD5E1;
        } else if (mColorTheme == 2) {
            bgColor = 0x050F07;
            roadColor = 0x1E4D2B;
            arrowColor = Graphics.COLOR_GREEN;
            textColor = Graphics.COLOR_WHITE;
            mutedColor = Graphics.COLOR_GREEN;
            accentColor = Graphics.COLOR_GREEN;
            beamColor = 0x0D3B1A;
        }

        dc.setColor(bgColor, bgColor);
        dc.clear();

        var isRot90 = (mHudStyle == 3);
        var drawMap = (mShowMap == 1 && mHudStyle != 2 && mInterpLen > 0);

        // 1. Interpolated vector street segments (zero trigonometry in onUpdate)
        if (drawMap) {
            if (!isRot90) {
                dc.setColor(beamColor, Graphics.COLOR_TRANSPARENT);
                dc.fillPolygon(mBeamPoly);
            }

            dc.setColor(roadColor, Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(3);
            var i = 0;
            while (i + 3 < mInterpLen) {
                var x1 = mInterpRoads[i];
                var y1 = mInterpRoads[i + 1];
                var x2 = mInterpRoads[i + 2];
                var y2 = mInterpRoads[i + 3];
                if (isRot90) {
                    dc.drawLine(240 - y1, x1, 240 - y2, x2);
                } else {
                    dc.drawLine(x1, y1, x2, y2);
                }
                i += 4;
            }
            dc.setPenWidth(1);

            // Vehicle chevron at (120, 165) or rotated 90 deg
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            dc.fillPolygon(isRot90 ? mCarPoly90 : mCarPoly);
        }

        // 2. Top HUD scrim for contrast
        if (drawMap && !isRot90) {
            var scrimH = (mHudStyle == 1) ? 74 : 94;
            dc.setColor(bgColor, bgColor);
            dc.fillRectangle(0, 0, 240, scrimH);
        }

        // 3. Maneuver arrow, distance, street
        var distFont = Graphics.FONT_MEDIUM;
        var streetFont = Graphics.FONT_TINY;
        if (mTextPreset == 1) {
            distFont = Graphics.FONT_SMALL;
            streetFont = Graphics.FONT_SMALL;
        } else if (mTextPreset == 2) {
            distFont = Graphics.FONT_LARGE;
            streetFont = Graphics.FONT_XTINY;
        } else if (mTextPreset == 3) {
            distFont = Graphics.FONT_LARGE;
            streetFont = Graphics.FONT_SMALL;
        }

        var popMul = 6 + mArrowPopStep; // 6..10 tenths for smooth entrance
        if (mHudStyle == 2) {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 120, 66, (36 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 114, Graphics.FONT_NUMBER_MILD, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 152, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else if (mHudStyle == 1) {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 76, 36, (18 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(146, 22, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 52, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else if (isRot90) {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 188, 78, (22 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(184, 118, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(152, 182, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 74, 44, (22 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(148, 28, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 68, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        }

        // 4. Speed Pill
        if (mShowSpeed == 1) {
            var unitTxt = (mSpeedUnit == 1) ? " mph" : " km/h";
            var spStr = mSpeed.toString() + unitTxt;
            var pillY = (mHudStyle == 2) ? 182 : 196;
            dc.setColor(bgColor, bgColor);
            dc.fillRoundedRectangle(72, pillY, 96, 28, 12);
            dc.setColor(accentColor, Graphics.COLOR_TRANSPARENT);
            dc.drawRoundedRectangle(72, pillY, 96, 28, 12);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, pillY + 3, Graphics.FONT_SMALL, spStr, Graphics.TEXT_JUSTIFY_CENTER);
        }

        // 5. Outer trip progress arc
        if (mProgress > 0) {
            var sweep = (mProgress * 360) / 100;
            if (sweep > 360) { sweep = 360; }
            dc.setColor(accentColor, Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(4);
            dc.drawArc(120, 120, 117, Graphics.ARC_CLOCKWISE, 90, 90 - sweep);
            dc.setPenWidth(1);
        }
    }

    hidden function drawManeuverArrow(dc as Graphics.Dc, m as Number, cx as Number, cy as Number, s as Number) as Void {
        if (m == 1) {
            var hs = s / 2;
            var poly = [
                [cx - hs, cy + s],
                [cx - hs, cy - (s / 3)],
                [cx + (s / 4), cy - (s / 3)],
                [cx + (s / 4), cy - (s * 3 / 4)],
                [cx + s, cy],
                [cx + (s / 4), cy + (s * 3 / 4)],
                [cx + (s / 4), cy + (s / 6)],
                [cx - (s / 6), cy + (s / 6)],
                [cx - (s / 6), cy + s]
            ];
            dc.fillPolygon(poly);
        } else if (m == 2) {
            var hs = s / 2;
            var poly = [
                [cx + hs, cy + s],
                [cx + hs, cy - (s / 3)],
                [cx - (s / 4), cy - (s / 3)],
                [cx - (s / 4), cy - (s * 3 / 4)],
                [cx - s, cy],
                [cx - (s / 4), cy + (s * 3 / 4)],
                [cx - (s / 4), cy + (s / 6)],
                [cx + (s / 6), cy + (s / 6)],
                [cx + (s / 6), cy + s]
            ];
            dc.fillPolygon(poly);
        } else if (m == 3) {
            var poly = [
                [cx - (s / 2), cy + s],
                [cx + (s / 3), cy - (s / 3)],
                [cx, cy - (s * 2 / 3)],
                [cx + s, cy - s],
                [cx + (s * 3 / 4), cy],
                [cx + (s / 2), cy - (s / 6)],
                [cx - (s / 6), cy + s]
            ];
            dc.fillPolygon(poly);
        } else if (m == 4) {
            var poly = [
                [cx + (s / 2), cy + s],
                [cx - (s / 3), cy - (s / 3)],
                [cx, cy - (s * 2 / 3)],
                [cx - s, cy - s],
                [cx - (s * 3 / 4), cy],
                [cx - (s / 2), cy - (s / 6)],
                [cx + (s / 6), cy + s]
            ];
            dc.fillPolygon(poly);
        } else if (m == 5) {
            dc.setPenWidth(5);
            dc.drawArc(cx, cy - (s / 4), s / 2, Graphics.ARC_CLOCKWISE, 180, 0);
            dc.drawLine(cx - (s / 2), cy - (s / 4), cx - (s / 2), cy + s);
            dc.setPenWidth(1);
            var tip = [
                [cx + (s / 2), cy + (s / 2)],
                [cx + (s / 6), cy - (s / 6)],
                [cx + s - (s / 6), cy - (s / 6)]
            ];
            dc.fillPolygon(tip);
        } else if (m == 6) {
            dc.setPenWidth(4);
            dc.drawCircle(cx, cy, s / 2);
            dc.drawLine(cx, cy + (s / 2), cx, cy + s);
            dc.setPenWidth(1);
            var exitTip = [
                [cx + (s / 2), cy],
                [cx + s, cy],
                [cx + (s * 3 / 4), cy - (s / 3)]
            ];
            dc.fillPolygon(exitTip);
        } else if (m == 7) {
            dc.setPenWidth(4);
            dc.drawCircle(cx, cy - (s / 6), s * 2 / 3);
            dc.setPenWidth(1);
            dc.fillCircle(cx, cy - (s / 6), s / 4);
            dc.setPenWidth(4);
            dc.drawLine(cx, cy + (s / 2), cx, cy + s);
            dc.setPenWidth(1);
        } else {
            var poly = [
                [cx, cy - s],
                [cx + (s * 2 / 3), cy - (s / 5)],
                [cx + (s / 4), cy - (s / 5)],
                [cx + (s / 4), cy + s],
                [cx - (s / 4), cy + s],
                [cx - (s / 4), cy - (s / 5)],
                [cx - (s * 2 / 3), cy - (s / 5)]
            ];
            dc.fillPolygon(poly);
        }
    }
}
