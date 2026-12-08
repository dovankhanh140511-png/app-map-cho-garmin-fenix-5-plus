import Toybox.Lang;
import Toybox.WatchUi;

class HudInputDelegate extends WatchUi.BehaviorDelegate {
    hidden var mApp as HudNavigationApp?;
    hidden var mView as HudNavigationView?;

    function initialize(app as HudNavigationApp?, view as HudNavigationView?) {
        BehaviorDelegate.initialize();
        mApp = app;
        mView = view;
    }

    function onSelect() as Boolean {
        var app = mApp;
        if (app != null) {
            app.sendCommandToPhone("next_leg");
        }
        return true;
    }

    function onKey(keyEvent as WatchUi.KeyEvent) as Boolean {
        var key = keyEvent.getKey();
        var app = mApp;
        var view = mView;
        if (key == WatchUi.KEY_UP) {
            if (app != null) {
                app.sendCommandToPhone("cycle_zoom");
            }
            return true;
        } else if (key == WatchUi.KEY_DOWN) {
            if (view != null) {
                view.cycleHudStyleLocal();
            }
            if (app != null) {
                app.sendCommandToPhone("cycle_hud");
            }
            return true;
        } else if (key == WatchUi.KEY_MENU) {
            if (app != null) {
                app.sendCommandToPhone("ping");
            }
            return true;
        }
        return false;
    }
}
