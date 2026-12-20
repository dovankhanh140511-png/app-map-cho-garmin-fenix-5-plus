import Toybox.Attention;
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Math;
import Toybox.Sensor;
import Toybox.Timer;
import Toybox.WatchUi;

class HudNavigationView extends WatchUi.View {
    // Telemetry state from Android phone
    hidden var mManeuver as Number = 0;
    hidden var mPrevManeuver as Number = 0;
    hidden var mDistMeters as Number = 150;
    hidden var mLastDistMeters as Number = 9999;
    hidden var mDistText as String = "150m";
    hidden var mStreet as String = "Ready";
    hidden var mSpeed as Number = 0;
    hidden var mSpeedUnit as Number = 0;
    hidden var mProgress as Number = 0;
    hidden var mHeading as Number = 0;
    hidden var mPrevHeading as Number = 0;
    hidden var mInterpHeading as Float = 0.0;
    hidden var mPrimaryMask as Number = 0;

    // Watch's own built-in compass (degrees 0..360 for physical 12-o'clock)
    hidden var mHasWatchCompass as Boolean = false;
    hidden var mWatchCompassDeg as Float = 0.0;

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
    hidden var mNightMode as Number = 0;

    // Flat vector segments [x1, y1, x2, y2, ...] (up to 18 segments = 72 ints)
    hidden var mRoads as Array<Number>? = null;
    hidden var mPrevRoads as Array<Number>? = null;
    hidden var mInterpRoads as Array<Number>;
    hidden var mInterpLen as Number = 0;

    // Lightweight frame-interpolation timer (~11 FPS) & adaptive watch compass timer
    hidden var mAnimTimer as Timer.Timer?;
    hidden var mCompassTimer as Timer.Timer?;
    hidden var mCompassIdleTicks as Number = 0;
    hidden var mAnimStep as Number = 9;
    hidden var mAnimMaxSteps as Number = 9;
    hidden var mArrowPopStep as Number = 4;

    // Vibration hysteresis flags
    hidden var mVibratedFar as Boolean = false;
    hidden var mVibratedNear as Boolean = false;

    // Pre-allocated straight vehicle chevron & beam polygons (normal & handlebar 90)
    hidden var mCarPoly;
    hidden var mBeamPoly;
    hidden var mCarPoly90;
    hidden var mBeamPoly90;

    // Bezel North ('N') and cardinal tick coordinates
    hidden var mNorthX as Number = 120;
    hidden var mNorthY as Number = 14;
    hidden var mEastX as Number = 226;
    hidden var mEastY as Number = 120;
    hidden var mSouthX as Number = 120;
    hidden var mSouthY as Number = 226;
    hidden var mWestX as Number = 14;
    hidden var mWestY as Number = 120;

    function initialize() {
        View.initialize();
        // Straight ahead UP (12 o'clock) around (120, 165)
        mCarPoly = [ [120, 152], [130, 174], [120, 168], [110, 174] ];
        mBeamPoly = [ [120, 162], [99, 125], [141, 125] ];

        // Straight ahead RIGHT (3 o'clock) around (76, 126) for Handlebar 90 mode
        mCarPoly90 = [ [90, 126], [68, 136], [74, 126], [68, 116] ];
        mBeamPoly90 = [ [80, 126], [120, 104], [120, 148] ];

        mInterpRoads = [] as Array<Number>;
        for (var k = 0; k < 72; k += 1) {
            mInterpRoads.add(0);
        }
        rebuildNorthGeometry();
    }

    function onShow() as Void {
        Sensor.enableSensorEvents(method(:onWatchSensor));
        sampleWatchCompass();
        startCompassTimer();
    }

    function onHide() as Void {
        Sensor.enableSensorEvents(null);
        stopCompassTimer();
        stopAnimTimer();
    }

    function onWatchSensor(info as Sensor.Info) as Void {
        if (applySensorInfo(info)) {
            rebuildNorthGeometry();
            WatchUi.requestUpdate();
        }
    }

    function onCompassTick() as Void {
        // When compass is steady, skip idle ticks (even more aggressively in Night MIP mode) to save MIP/CPU battery
        var isNightMip = (mColorTheme == 3 || mNightMode == 1);
        var idleGate = isNightMip ? 6 : 10;
        var idleMod = isNightMip ? 5 : 3;
        if (mCompassIdleTicks >= idleGate && (mCompassIdleTicks % idleMod) != 0) {
            mCompassIdleTicks += 1;
            return;
        }
        if (sampleWatchCompass()) {
            mCompassIdleTicks = 0;
            rebuildNorthGeometry();
            WatchUi.requestUpdate();
        } else if (mCompassIdleTicks < 1000) {
            mCompassIdleTicks += 1;
        }
    }

    hidden function sampleWatchCompass() as Boolean {
        var info = Sensor.getInfo();
        return applySensorInfo(info);
    }

    hidden function applySensorInfo(info as Sensor.Info?) as Boolean {
        if (info == null || info.heading == null) {
            return false;
        }
        var hRad = (info.heading as Numeric).toFloat();
        var deg = (hRad * 180.0) / 3.14159265;
        while (deg < 0.0) { deg += 360.0; }
        while (deg >= 360.0) { deg -= 360.0; }

        if (!mHasWatchCompass) {
            mHasWatchCompass = true;
            mWatchCompassDeg = deg;
            return true;
        }

        var diff = deg - mWatchCompassDeg;
        if (diff > 180.0) { diff -= 360.0; }
        else if (diff < -180.0) { diff += 360.0; }

        var absDiff = (diff < 0.0) ? -diff : diff;
        if (absDiff < 2.5) {
            return false;
        }

        var next = mWatchCompassDeg + (diff * 0.48);
        while (next < 0.0) { next += 360.0; }
        while (next >= 360.0) { next -= 360.0; }
        mWatchCompassDeg = next;
        return true;
    }

    function updateFromPhone(data as Dictionary) as Void {
        var oldRoads = mRoads;
        var oldHeading = mHeading;
        var roadsUpdated = false;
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
        v = data["nm"]; if (v instanceof Number) { mNightMode = v; }
        v = data["hd"]; if (v instanceof Number) { mHeading = v; }
        v = data["pm"]; if (v instanceof Number) { mPrimaryMask = v; }
        v = data["rd"]; if (v instanceof Array) { mRoads = v as Array<Number>; roadsUpdated = true; }

        mAnimMaxSteps = (mColorTheme == 3 || mNightMode == 1) ? 5 : 9;

        if (mManeuver != mPrevManeuver) {
            mPrevManeuver = mManeuver;
            mArrowPopStep = 0;
        }

        var hDiff = mHeading - oldHeading;
        if (hDiff < 0) { hDiff = -hDiff; }

        var nextRoads = mRoads;
        var hasRoadMotion = (roadsUpdated && oldRoads != null && nextRoads != null);
        var hasHeadingMotion = (!mHasWatchCompass && hDiff >= 3);

        mPrevHeading = oldHeading;

        if ((hasRoadMotion || hasHeadingMotion) && mHudStyle != 2) {
            mPrevRoads = oldRoads;
            mAnimStep = 1;
            rebuildInterpRoads();
            rebuildInterpHeading();
            startAnimTimer();
        } else {
            mPrevRoads = nextRoads;
            mAnimStep = mAnimMaxSteps;
            mInterpHeading = mHeading.toFloat();
            copyTargetToInterp();
            rebuildNorthGeometry();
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
            rebuildInterpHeading();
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

    hidden function startCompassTimer() as Void {
        if (mCompassTimer == null) {
            mCompassIdleTicks = 0;
            var t = new Timer.Timer();
            mCompassTimer = t;
            t.start(method(:onCompassTick), 200, true);
        }
    }

    hidden function stopCompassTimer() as Void {
        var t = mCompassTimer;
        if (t != null) {
            t.stop();
            mCompassTimer = null;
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

    hidden function rebuildInterpHeading() as Void {
        var diff = mHeading - mPrevHeading;
        if (diff > 180) { diff -= 360; }
        else if (diff < -180) { diff += 360; }
        var frac = mAnimStep.toFloat() / mAnimMaxSteps.toFloat();
        mInterpHeading = mPrevHeading.toFloat() + (diff.toFloat() * frac);
        rebuildNorthGeometry();
    }

    // Physical North ('N') & cardinal ticks relative to watch's own 12-o'clock compass
    hidden function rebuildNorthGeometry() as Void {
        var dialHeading = mHasWatchCompass ? mWatchCompassDeg : mInterpHeading;
        var northRad = (-dialHeading * 3.14159265) / 180.0;
        var r = 106.0;
        mNorthX = (120.0 + r * Math.sin(northRad)).toNumber();
        mNorthY = (120.0 - r * Math.cos(northRad)).toNumber();

        var eastRad = northRad + (3.14159265 * 0.5);
        mEastX = (120.0 + r * Math.sin(eastRad)).toNumber();
        mEastY = (120.0 - r * Math.cos(eastRad)).toNumber();

        var southRad = northRad + 3.14159265;
        mSouthX = (120.0 + r * Math.sin(southRad)).toNumber();
        mSouthY = (120.0 - r * Math.cos(southRad)).toNumber();

        var westRad = northRad - (3.14159265 * 0.5);
        mWestX = (120.0 + r * Math.sin(westRad)).toNumber();
        mWestY = (120.0 - r * Math.cos(westRad)).toNumber();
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

    hidden function formatCompassLabel(degFloat as Float) as String {
        var d = degFloat.toNumber() % 360;
        if (d < 0) { d += 360; }
        var card = "N";
        if (d >= 338 || d < 23) { card = "N"; }
        else if (d < 68) { card = "NE"; }
        else if (d < 113) { card = "E"; }
        else if (d < 158) { card = "SE"; }
        else if (d < 203) { card = "S"; }
        else if (d < 248) { card = "SW"; }
        else if (d < 293) { card = "W"; }
        else { card = "NW"; }
        return card + " " + d.toString();
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        var bgColor = Graphics.COLOR_BLACK;
        var roadColor = Graphics.COLOR_DK_GRAY;
        var arrowColor = Graphics.COLOR_YELLOW;
        var textColor = Graphics.COLOR_WHITE;
        var mutedColor = Graphics.COLOR_LT_GRAY;
        var accentColor = Graphics.COLOR_BLUE;
        var beamColor = 0x004466;

        var isNightUltra = (mColorTheme == 3);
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
        } else if (isNightUltra) {
            bgColor = Graphics.COLOR_BLACK;
            roadColor = Graphics.COLOR_DK_GRAY;
            arrowColor = Graphics.COLOR_YELLOW;
            textColor = Graphics.COLOR_WHITE;
            mutedColor = Graphics.COLOR_LT_GRAY;
            accentColor = 0x00FFFF;
            beamColor = Graphics.COLOR_BLACK;
        }

        dc.setColor(bgColor, bgColor);
        dc.clear();

        var isRot90 = (mHudStyle == 3);
        var drawMap = (mShowMap == 1 && mHudStyle != 2);

        // Effective forward compass direction of the watch itself
        var dialHeading = mHasWatchCompass ? mWatchCompassDeg : mInterpHeading;
        var forwardHeading = isRot90 ? (dialHeading + 90.0) : dialHeading;
        while (forwardHeading >= 360.0) { forwardHeading -= 360.0; }

        // Relative rotation from phone GPS-projected map to watch's real straight direction
        var cosR = 1.0;
        var sinR = 0.0;
        if (mHasWatchCompass) {
            var relDeg = forwardHeading - mHeading.toFloat();
            while (relDeg > 180.0) { relDeg -= 360.0; }
            while (relDeg < -180.0) { relDeg += 360.0; }
            var relRad = (-relDeg * 3.14159265) / 180.0;
            cosR = Math.cos(relRad).toFloat();
            sinR = Math.sin(relRad).toFloat();
        }

        // 1. Radar rings, watch-compass-oriented vector roads & straight-ahead watch chevron
        if (drawMap) {
            var cxRing = isRot90 ? 76 : 120;
            var cyRing = isRot90 ? 126 : 165;
            var rInner = isRot90 ? 42 : 52;
            var rOuter = isRot90 ? 82 : 102;
            dc.setColor(roadColor, Graphics.COLOR_TRANSPARENT);
            dc.drawCircle(cxRing, cyRing, rInner);
            dc.drawCircle(cxRing, cyRing, rOuter);

            if (!isNightUltra) {
                dc.setColor(beamColor, Graphics.COLOR_TRANSPARENT);
                dc.fillPolygon(isRot90 ? mBeamPoly90 : mBeamPoly);
            }

            if (mInterpLen > 0) {
                // Secondary streets first (1px thin in Night MIP mode to save pixel transitions)
                dc.setColor(roadColor, Graphics.COLOR_TRANSPARENT);
                dc.setPenWidth(isNightUltra ? 1 : 2);
                var i = 0;
                var segIdx = 0;
                while (i + 3 < mInterpLen) {
                    if ((mPrimaryMask & (1 << segIdx)) == 0) {
                        drawOrientedSegment(
                            dc,
                            mInterpRoads[i], mInterpRoads[i + 1],
                            mInterpRoads[i + 2], mInterpRoads[i + 3],
                            cosR, sinR, isRot90
                        );
                    }
                    i += 4;
                    segIdx += 1;
                }

                // Primary route on top
                dc.setColor(accentColor, Graphics.COLOR_TRANSPARENT);
                dc.setPenWidth(5);
                i = 0;
                segIdx = 0;
                while (i + 3 < mInterpLen) {
                    if ((mPrimaryMask & (1 << segIdx)) != 0) {
                        drawOrientedSegment(
                            dc,
                            mInterpRoads[i], mInterpRoads[i + 1],
                            mInterpRoads[i + 2], mInterpRoads[i + 3],
                            cosR, sinR, isRot90
                        );
                    }
                    i += 4;
                    segIdx += 1;
                }
                dc.setPenWidth(1);
            }

            // Straight-ahead watch chevron (points straight along watch's physical axis)
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            dc.fillPolygon(isRot90 ? mCarPoly90 : mCarPoly);
        }

        // 2. Top & bottom HUD scrims for contrast (Handlebar 90 keeps center forward lane 100% open)
        if (drawMap) {
            if (isRot90) {
                dc.setColor(bgColor, bgColor);
                dc.fillRectangle(0, 0, 240, 68);
                dc.fillRectangle(0, 184, 240, 56);
                dc.setColor(roadColor, Graphics.COLOR_TRANSPARENT);
                dc.drawLine(20, 68, 220, 68);
            } else {
                var scrimH = (mHudStyle == 1) ? 68 : 76;
                dc.setColor(bgColor, bgColor);
                dc.fillRectangle(0, 0, 240, scrimH);
            }
        }

        // 3. Cardinal E/S/W ticks & prominent North ('N') badge orbiting outer bezel
        dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
        dc.fillCircle(mEastX, mEastY, 3);
        dc.fillCircle(mSouthX, mSouthY, 3);
        dc.fillCircle(mWestX, mWestY, 3);

        dc.setColor(Graphics.COLOR_RED, Graphics.COLOR_TRANSPARENT);
        dc.fillCircle(mNorthX, mNorthY, 10);
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
        dc.drawText(mNorthX, mNorthY - 9, Graphics.FONT_XTINY, "N", Graphics.TEXT_JUSTIFY_CENTER);

        // 4. Maneuver arrow, distance, street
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

        var popMul = 6 + mArrowPopStep; // 6..10 tenths
        if (mHudStyle == 2) {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 120, 62, (34 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 108, Graphics.FONT_NUMBER_MILD, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 148, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else if (mHudStyle == 1) {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 76, 32, (16 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(146, 18, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 47, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else if (isRot90) {
            // Optimized Handlebar 90: compact top HUD so center forward map lane stays wide open
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 82, 30, (13 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(144, 17, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 46, Graphics.FONT_XTINY, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        } else {
            dc.setColor(arrowColor, Graphics.COLOR_TRANSPARENT);
            drawManeuverArrow(dc, mManeuver, 76, 34, (17 * popMul) / 10);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(146, 18, distFont, mDistText, Graphics.TEXT_JUSTIFY_CENTER);
            dc.setColor(mutedColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, 52, streetFont, mStreet, Graphics.TEXT_JUSTIFY_CENTER);
        }

        // 5. Bottom Speed Pill + Live Watch Compass Heading Pill
        var compassTxt = formatCompassLabel(forwardHeading);
        var pillY = (mHudStyle == 2) ? 180 : (isRot90 ? 188 : 192);

        if (mShowSpeed == 1) {
            var unitTxt = (mSpeedUnit == 1) ? " mph" : " km/h";
            var spStr = mSpeed.toString() + unitTxt;
            // Side-by-side inside round bezel (total x = 52..188 fits safely inside y=188..214)
            if (!isNightUltra) {
                dc.setColor(bgColor, bgColor);
                dc.fillRoundedRectangle(52, pillY, 76, 26, 11);
                dc.fillRoundedRectangle(132, pillY, 56, 26, 11);
            }

            dc.setColor(accentColor, Graphics.COLOR_TRANSPARENT);
            dc.drawRoundedRectangle(52, pillY, 76, 26, 11);
            dc.setColor(isNightUltra ? mutedColor : Graphics.COLOR_RED, Graphics.COLOR_TRANSPARENT);
            dc.drawRoundedRectangle(132, pillY, 56, 26, 11);

            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(90, pillY + 3, Graphics.FONT_XTINY, spStr, Graphics.TEXT_JUSTIFY_CENTER);
            dc.drawText(160, pillY + 3, Graphics.FONT_XTINY, compassTxt, Graphics.TEXT_JUSTIFY_CENTER);
        } else {
            if (!isNightUltra) {
                dc.setColor(bgColor, bgColor);
                dc.fillRoundedRectangle(84, pillY, 72, 26, 11);
            }
            dc.setColor(isNightUltra ? mutedColor : Graphics.COLOR_RED, Graphics.COLOR_TRANSPARENT);
            dc.drawRoundedRectangle(84, pillY, 72, 26, 11);
            dc.setColor(textColor, Graphics.COLOR_TRANSPARENT);
            dc.drawText(120, pillY + 3, Graphics.FONT_XTINY, compassTxt, Graphics.TEXT_JUSTIFY_CENTER);
        }

        // 6. Outer trip progress arc
        if (mProgress > 0) {
            var sweep = (mProgress * 360) / 100;
            if (sweep > 360) { sweep = 360; }
            dc.setColor(accentColor, Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(4);
            dc.drawArc(120, 120, 117, Graphics.ARC_CLOCKWISE, 90, 90 - sweep);
            dc.setPenWidth(1);
        }
    }

    hidden function drawOrientedSegment(
        dc as Graphics.Dc,
        x1In as Number, y1In as Number,
        x2In as Number, y2In as Number,
        cosR as Float, sinR as Float,
        isRot90 as Boolean
    ) as Void {
        var x1 = x1In;
        var y1 = y1In;
        var x2 = x2In;
        var y2 = y2In;

        if (mHasWatchCompass) {
            var dx1 = x1.toFloat() - 120.0;
            var dy1 = y1.toFloat() - 165.0;
            x1 = (120.0 + (dx1 * cosR - dy1 * sinR)).toNumber();
            y1 = (165.0 + (dx1 * sinR + dy1 * cosR)).toNumber();

            var dx2 = x2.toFloat() - 120.0;
            var dy2 = y2.toFloat() - 165.0;
            x2 = (120.0 + (dx2 * cosR - dy2 * sinR)).toNumber();
            y2 = (165.0 + (dx2 * sinR + dy2 * cosR)).toNumber();
        }

        if (isRot90) {
            // Map vehicle pivot (120, 165) -> (76, 126) pointing forward toward 3 o'clock
            var rx1 = (240 - y1) + 1;
            var ry1 = x1 + 6;
            var rx2 = (240 - y2) + 1;
            var ry2 = x2 + 6;
            dc.drawLine(rx1, ry1, rx2, ry2);
        } else {
            dc.drawLine(x1, y1, x2, y2);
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
