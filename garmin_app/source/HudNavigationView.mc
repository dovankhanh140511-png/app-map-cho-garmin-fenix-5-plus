using Toybox.Attention;
using Toybox.Graphics;
using Toybox.WatchUi;

class HudNavigationView extends WatchUi.View {
    // Telemetry state
    hidden var mManeuver = 0;
    hidden var mDistMeters = 150;
    hidden var mLastDistMeters = 9999;
    hidden var mDistText = "150m";
    hidden var mStreet = "Ready";
    hidden var mSpeed = 0;
    hidden var mSpeedUnit = 0;
    hidden var mProgress = 0;

    // Display settings synced from Android Watch Studio
    hidden var mHudStyle = 0;
    hidden var mColorTheme = 0;
    hidden var mTextPreset = 0;
    hidden var mShowMap = 1;
    hidden var mShowSpeed = 1;
    hidden var mVibLevel = 2;
    hidden var mVibFar = 100;
    hidden var mVibNear = 30;
    hidden var mZoomRadius = 200;

    // Flat vector segments [x1, y1, x2, y2, ...] (up to 18 segments = 72 ints)
    hidden var mRoads = null;

    // Vibration hysteresis flags
    hidden var mVibratedFar = false;
    hidden var mVibratedNear = false;

    // Pre-allocated vehicle chevron polygons to minimize GC in onUpdate
    hidden var mCarPoly;
    hidden var mCarPoly90;

    function initialize() {
        View.initialize();
        mCarPoly = [ [120, 153], [129, 173], [120, 168], [111, 173] ];
        mCarPoly90 = [ [87, 120], [67, 129], [72, 120], [67, 111] ];
    }

    function updateFromPhone(data) {
        if (data.hasKey("m")) { mManeuver = data["m"]; }
        if (data.hasKey("d")) { mDistMeters = data["d"]; }
        if (data.hasKey("dt")) { mDistText = data["dt"]; }
        if (data.hasKey("st")) { mStreet = data["st"]; }
        if (data.hasKey("sp")) { mSpeed = data["sp"]; }
        if (data.hasKey("su")) { mSpeedUnit = data["su"]; }
        if (data.hasKey("pr")) { mProgress = data["pr"]; }
        if (data.hasKey("hs")) { mHudStyle = data["hs"]; }
        if (data.hasKey("ct")) { mColorTheme = data["ct"]; }
        if (data.hasKey("tp")) { mTextPreset = data["tp"]; }
        if (data.hasKey("sm")) { mShowMap = data["sm"]; }
        if (data.hasKey("ss")) { mShowSpeed = data["ss"]; }
        if (data.hasKey("vl")) { mVibLevel = data["vl"]; }
        if (data.hasKey("vf")) { mVibFar = data["vf"]; }
        if (data.hasKey("vn")) { mVibNear = data["vn"]; }
        if (data.hasKey("zm")) { mZoomRadius = data["zm"]; }
        if (data.hasKey("rd")) { mRoads = data["rd"]; }

        checkTurnVibration();
        WatchUi.requestUpdate();
    }

    function cycleHudStyleLocal() {
        mHudStyle = (mHudStyle + 1) % 4;
        WatchUi.requestUpdate();
    }

    hidden function checkTurnVibration() {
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

    function onUpdate(dc) {
        var bgColor = Graphics.COLOR_BLACK;
        var roadColor = Graphics.COLOR_DK_GRAY;
        var arrowColor = Graphics.COLOR_YELLOW;
        var textColor = Graphics.COLOR_WHITE;
        var mutedColor = Graphics.COLOR_LT_GRAY;
        var accentColor = Graphics.COLOR_BLUE;

        if (mColorTheme == 1) {
            bgColor = Graphics.COLOR_WHITE;
            roadColor = Graphics.COLOR_LT_GRAY;
            arrowColor = Graphics.COLOR_BLACK;
            textColor = Graphics.COLOR_BLACK;
            mutedColor = Graphics.COLOR_DK_GRAY;
            accentColor = Graphics.COLOR_BLUE;
        } else if (mColorTheme == 2) {
            bgColor = 0x050F07;
            roadColor = 0x1E4D2B;
            arrowColor = Graphics.COLOR_GREEN;
            textColor = Graphics.COLOR_WHITE;
            mutedColor = Graphics.COLOR_GREEN;
            accentColor = Graphics.COLOR_GREEN;
        }

        dc.setColor(bgColor, bgColor);
        dc.clear();

        var isRot90 = (mHudStyle == 3);
        var drawMap = (mShowMap == 1 && mHudStyle != 2 && mRoads != null);

        // 1. Vector street segments (zero trigonometry in onUpdate)
        if (drawMap) {
            dc.setColor(roadColor, Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(3);
            var n = mRoads.size();
            var i = 0;
            while (i + 3 < n) {
                var x1 = mRoads[i];
                var y1 = mRoads[i + 1];
                var x2 = mRoads[i + 2];
                var y2 = mRoads[i + 3];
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

        if (mHudStyle == 2) {
            // Minimal Large HUD
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 120, 66, 36);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 114, Graphics.FONT_NUMBER_MILD, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 152, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else if (mHudStyle == 1) {
            // Map Focus
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 76, 36, 18);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(146, 22, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 52, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else if (isRot90) {
            // Handlebar 90-degree layout (HUD on right side)
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 188, 78, 22);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(184, 118, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(152, 182, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else {
            // Balanced Map + HUD (default)
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 74, 44, 22);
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

    hidden function drawManeuverArrow(dc, m, cx, cy, s) {
        if (m == 1) {
            // Right turn polygon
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
            // Left turn polygon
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
            // Slight right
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
            // Slight left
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
            // U-Turn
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
            // Roundabout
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
            // Destination target
            dc.setPenWidth(4);
            dc.drawCircle(cx, cy - (s / 6), s * 2 / 3);
            dc.setPenWidth(1);
            dc.fillCircle(cx, cy - (s / 6), s / 4);
            dc.setPenWidth(4);
            dc.drawLine(cx, cy + (s / 2), cx, cy + s);
            dc.setPenWidth(1);
        } else {
            // Straight arrow (default)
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
