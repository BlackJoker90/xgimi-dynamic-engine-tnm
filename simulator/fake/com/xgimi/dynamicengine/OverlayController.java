package com.xgimi.dynamicengine;
final class OverlayController { interface Callback{void onConfigChanged();void onHudToggled(boolean e);} boolean hud,panel;
 OverlayController(android.content.Context c,ConfigStore s,Callback cb){} boolean isPanelVisible(){return panel;} String getLastOverlayError(){return "";} int getHudExcludePx(){return hud?64:0;} void setHudVisible(boolean b){hud=b;} void hidePanel(){panel=false;} void togglePanel(){panel=!panel;} void onAccessibilityUnbound(){} void updateTelemetry(DynamicEngineService.TelemetrySnapshot s){} }
