using Toybox.Application;
using Toybox.Communications;
using Toybox.WatchUi;

class CommTxListener extends Communications.ConnectionListener {
    function initialize() {
        ConnectionListener.initialize();
    }

    function onComplete() {
    }

    function onError() {
    }
}

class HudNavigationApp extends Application.AppBase {
    hidden var mView;
    hidden var mDelegate;

    function initialize() {
        AppBase.initialize();
    }

    function onStart(state) {
        Communications.registerForPhoneAppMessages(method(:onPhoneMessage));
    }

    function onStop(state) {
    }

    function getInitialView() {
        mView = new HudNavigationView();
        mDelegate = new HudInputDelegate(self, mView);
        return [ mView, mDelegate ];
    }

    function onPhoneMessage(msg) {
        if (msg == null || msg.data == null) {
            return;
        }
        var data = msg.data;
        if (data instanceof Toybox.Lang.Dictionary) {
            if (data.hasKey("cmd")) {
                var cmd = data["cmd"];
                if ("ping".equals(cmd)) {
                    sendCommandToPhone("pong");
                    return;
                }
            }
            if (mView != null) {
                mView.updateFromPhone(data);
            }
        }
    }

    function sendCommandToPhone(cmdStr) {
        var payload = { "cmd" => cmdStr };
        Communications.transmit(payload, null, new CommTxListener());
    }
}
