import Toybox.Application;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.WatchUi;

class CommTxListener extends Communications.ConnectionListener {
    function initialize() {
        ConnectionListener.initialize();
    }

    function onComplete() as Void {
    }

    function onError() as Void {
    }
}

class HudNavigationApp extends Application.AppBase {
    hidden var mView as HudNavigationView?;
    hidden var mDelegate as HudInputDelegate?;

    function initialize() {
        AppBase.initialize();
    }

    function onStart(state as Dictionary?) as Void {
        Communications.registerForPhoneAppMessages(method(:onPhoneMessage));
    }

    function onStop(state as Dictionary?) as Void {
    }

    function getInitialView() as [Views] or [Views, InputDelegates] {
        var view = new HudNavigationView();
        var delegate = new HudInputDelegate(self, view);
        mView = view;
        mDelegate = delegate;
        return [ view, delegate ];
    }

    function onPhoneMessage(msg as Communications.PhoneAppMessage) as Void {
        var data = msg.data;
        if (data instanceof Dictionary) {
            var dict = data as Dictionary;
            if (dict.hasKey("cmd")) {
                var cmd = dict["cmd"];
                if (cmd instanceof String && cmd.equals("ping")) {
                    var pingView = mView;
                    if (pingView != null) {
                        pingView.onPingReceived();
                    }
                    sendCommandToPhone("pong");
                    return;
                }
            }
            var view = mView;
            if (view != null) {
                view.updateFromPhone(dict);
            }
        }
    }

    function sendCommandToPhone(cmdStr as String) as Void {
        var payload = { "cmd" => cmdStr };
        Communications.transmit(payload, null, new CommTxListener());
    }
}
