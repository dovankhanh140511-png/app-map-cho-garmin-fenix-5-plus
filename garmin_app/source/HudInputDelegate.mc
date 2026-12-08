using Toybox.WatchUi;

class HudInputDelegate extends WatchUi.BehaviorDelegate {
    hidden var mApp;
    hidden var mView;

    function initialize(app, view) {
        BehaviorDelegate.initialize();
        mApp = app;
        mView = view;
    }

    function onSelect() {
        if (mApp != null) {
            mApp.sendCommandToPhone("next_leg");
        }
        return true;
    }

    function onKey(keyEvent) {
        var key = keyEvent.getKey();
        if (key == WatchUi.KEY_UP) {
            if (mApp != null) {
                mApp.sendCommandToPhone("cycle_zoom");
            }
            return true;
        } else if (key == WatchUi.KEY_DOWN) {
            if (mView != null) {
                mView.cycleHudStyleLocal();
            }
            if (mApp != null) {
                mApp.sendCommandToPhone("cycle_hud");
            }
            return true;
        } else if (key == WatchUi.KEY_MENU) {
            if (mApp != null) {
                mApp.sendCommandToPhone("ping");
            }
            return true;
        }
        return false;
    }
}
