import Toybox.Attention;
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.WatchUi;

class HudNavigationView extends WatchUi.View {
    // Telemetry state
    hidden var mManeuver as Number = 0;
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

    // Vibration hysteresis flags
    hidden var mVibratedFar as Boolean = false;
    hidden var mVibratedNear as Boolean = false;

    // Pre-allocated vehicle chevron polygons to minimize GC in onUpdate
    hidden var mCarPoly;
    hidden var mCarPoly90;

    function initialize() {
        View.initialize();
        mCarPoly = [ [120, 153], [129, 173], [120, 168], [111, 173] ];
        mCarPoly90 = [ [87, 120], [67, 129], [72, 120], [67, 111] ];
    }

    function updateFromPhone(data as Dictionary) as Void {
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

        checkTurnVibration();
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
        var roads = mRoads;
        var drawMap = (mShowMap == 1 && mHudStyle != 2 && roads != null);

        // 1. Vector street segments (zero trigonometry in onUpdate)
        if (drawMap && roads != null) {
            dc.setColor(roadColor, Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(3);
            var n = roads.size();
            var i = 0;
            while (i + 3 < n) {
                var x1 = roads[i];
                var y1 = roads[i + 1];
                var x2 = roads[i + 2];
                var y2 = roads[i + 3];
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

    hidden function drawManeuverArrow(dc as Graphics.Dc, m as Number, cx as Number, cy as Number, s as Number) as Void {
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
