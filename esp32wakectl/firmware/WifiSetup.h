#pragma once

#include <Arduino.h>

constexpr uint8_t MaxTargets = 8;

String wifiPairingCode();
String setupSsid();
String setupPassword();
bool openWifiSetup();
void closeWifiSetup();
bool wifiSetupOpen();
bool wifiSetupSaved();

// Shared with the USB configuration commands.
String readConfig();
const char *storeConfig(const String &input, bool patch);
