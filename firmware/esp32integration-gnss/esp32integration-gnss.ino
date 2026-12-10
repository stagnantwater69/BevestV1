// =============================================================================
//  BeVest — Complete Smart Wearable IoT Vest Firmware (Multi-GNSS Edition)
//  Combines Full Sensor Telemetry + In-App BLE Wi-Fi Provisioning + u-blox
//  NEO-M8N GNSS
//
//  HARDWARE INTEGRATION:
//  - ESP32 Development Board (ESP32-WROOM-32 / DevKit v1)
//  - GNSS u-blox NEO-M8N (HardwareSerial2: RX=GPIO16, TX=GPIO17) -> Concurrent
//  GPS + GLONASS + Galileo + SBAS
//  - MPU6050 6-DoF IMU (I2C: SDA=GPIO21, SCL=GPIO22) -> Fall & Motion Detection
//  - MAX30102 Pulse Oximeter (I2C: SDA=GPIO21, SCL=GPIO22) -> Heart Rate & SpO2
//  - DS18B20 Digital Thermometer (OneWire: GPIO4) -> Body Temperature
//  - Physical Safety/SOS Button (GPIO15 / D15 with INPUT_PULLUP) -> 1-click
//  Safety Response / 3s Worker Trigger
//  - On-Board BOOT Button (GPIO0 with INPUT_PULLUP) -> 3-second Resetsdx                                                               
//  (Independent of D15)
//  - Active Buzzer (GPIO25 or GPIO2) -> Siren & Auditory Feedback
//  - On-Board LED (GPIO2) -> BLE Pairing Blinker / Online Indicator
//  - Battery Voltage Divider (GPIO35 / ADC1_CH7, 100k/100k) -> Live 18650
//  Battery SoC %
//
//  CLOUD & APP WORKFLOW:
//  1. On first boot (or after reset), ESP32 enters BLE Pairing Mode.
//     Advertised BLE Name: BEVEST-<CLEAN_MAC> (e.g. BEVEST-582ABD717D42)
//  2. Bevest Mobile App connects over BLE, scans vest QR, and sends Wi-Fi
//  credentials.
//  3. ESP32 connects to Wi-Fi, saves credentials to NVS Flash (Preferences),
//     reports status code 2 (SUCCESS) back to the app, shuts down BLE to
//     reclaim 100% of RAM, and begins real-time telemetry streaming to Firebase
//     Realtime Database.
//  4. Stream target:
//     - Live Readings: /liveReadings/{workerId} (1s interval)
//     - Vest Status:   /vestsLive/{vestId}     (10s interval)
//
//  =============================================================================
//  ⚠️ IMPORTANT ARDUINO IDE COMPILATION SETTINGS:
//  Because this sketch combines both the Bluetooth LE stack and Firebase/SSL,
//  you MUST select a partition scheme with at least 1.9MB app space:
//
//    Tools -> Board            -> "ESP32 Dev Module" (or your specific ESP32)
//    Tools -> Partition Scheme -> "Huge APP (3MB No OTA/1MB SPIFFS)"
//                                 OR "Minimal SPIFFS (1.9MB APP with OTA/190KB
//                                 SPIFFS)"
//
//  If left at default (1.2MB), Arduino IDE will show:
//  "text section exceeds available space in board"
//  =============================================================================
//  REQUIRED LIBRARIES (Install via Arduino IDE Library Manager):
//  1. Firebase ESP32 Client (by Mobizt)
//  2. TinyGPSPlus (by Mikal Hart)
//  3. Adafruit MPU6050 + Adafruit Sensor
//  4. SparkFun MAX3010x Pulse and Proximity Sensor Library
//  5. DallasTemperature + OneWire (by Miles Burton / Paul Stoffregen)
//  =============================================================================

#include "rom/rtc.h"
#include "soc/rtc_cntl_reg.h"
#include "soc/soc.h"
#include <Adafruit_MPU6050.h>
#include <Adafruit_Sensor.h>
#include <BLE2902.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <DallasTemperature.h>
#include <HardwareSerial.h>
#include <MAX30105.h>
#include <OneWire.h>
#include <Preferences.h>
#include <TinyGPSPlus.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <Wire.h>
#include <heartRate.h>
#include <math.h>
#include <time.h>

// Firebase ESP Client (Uses installed FirebaseESP32 library)
#include <FirebaseESP32.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>
#include <addons/RTDBHelper.h>
#include <addons/TokenHelper.h>

// ── BLE GATT Provisioning UUIDs (Matches Bevest Mobile App)
// ───────────────────
#define SERVICE_UUID "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define CONFIG_CHAR_UUID "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define STATUS_CHAR_UUID "1c95d5e3-d8f7-413a-bf3d-7a2e5d7be87e"

// ── Firebase Configuration ───────────────────────────────────────────────────
#define FIREBASE_API_KEY "AIzaSyBJMgiehdzS4V_La39159w3NZ5yeeTIwYU"
#define FIREBASE_DATABASE_URL                                                  \
  "bevest-70698-default-rtdb.asia-southeast1.firebasedatabase.app"

// Shared Device Service Account (Used by all BeVest ESP32 units simultaneously)
#define DEVICE_EMAIL "vest@bevest.com"
#define DEVICE_PASSWORD "vest1234"

// ── Default Fallbacks (Overridden by NVS / In-App Provisioning)
// ───────────────
#define DEFAULT_VEST_ID "VEST-001"
#define DEFAULT_WORKER_ID "WRK-001"

// ── Pin Definitions ──────────────────────────────────────────────────────────
#define GPS_RX_PIN 16 // ESP32 RX2 <- GPS TX
#define GPS_TX_PIN 17 // ESP32 TX2 -> GPS RX
// I2C Bus: SDA = GPIO 21, SCL = GPIO 22 (shared by MPU6050 and MAX30102)

#define I2C_SDA_PIN 21
#define I2C_SCL_PIN 22
#define DS18B20_PIN 4         // OneWire Temperature Data
#define SOS_BUTTON_PIN 15     // External SOS push button to GND (INPUT_PULLUP)
#define ONBOARD_BOOT_BUTTON 0 // Built-in BOOT button on ESP32 board
#define ONBOARD_LED_PIN 2     // Built-in Blue LED on ESP32 board
#define BUZZER_PIN 25 // Active Buzzer (change to 2 if buzzer is on GPIO2)
#define BATTERY_ADC_PIN                                                        \
  35 // Battery Voltage Divider (100k/100k) on ADC1_CH7 (Input Only)

// ── Battery Voltage Divider & Calibration ────────────────────────────────────
#define VOLTAGE_DIVIDER_RATIO 2.0f // (R1 + R2) / R2 = (100k + 100k) / 100k
#define ADC_REF_CALIBRATION                                                    \
  1.092f // Tune with multimeter: (Measured V / Serial Reported V)
#define BATTERY_SAMPLE_MS 5000 // Sample battery voltage every 5 seconds

// ── RTC Memory for EN Double-Click & Clean Reboot Into BLE Mode ──────────────
RTC_DATA_ATTR int rtcDoubleTapFlag = 0;
RTC_DATA_ATTR int rtcForceBlePairing = 0;

// ── Timing & Intervals ───────────────────────────────────────────────────────
#define PUSH_INTERVAL_MS 2500     // Telemetry push to Firebase every 2.5s
#define VESTLIVE_INTERVAL_MS 5000 // Heartbeat to /vestsLive every 5s
#define FALL_COOLDOWN_MS 6000     // Hold fall status for 6s before resolving
#define SAFETY_RESPONSE_TIMEOUT_MS                                             \
  15000 // 15-second buzzer window for worker safety response (D15 1-click)
#define WORKER_TRIGGER_HOLD_MS                                                 \
  3000 // 3-second hold on D15 to initiate Worker Trigger Alert to SSO
#define HR_AVG_SIZE 4 // Moving average window for heart rate

// ── Vital Safety Thresholds ──────────────────────────────────────────────────
#define TEMP_HIGH_ALERT 38.0f // Heatstroke threshold (°C)
#define HR_HIGH_ALERT 120     // Tachycardia threshold (BPM)
#define HR_LOW_ALERT 45       // Bradycardia threshold (BPM)
#define SPO2_LOW_ALERT 90     // Hypoxia threshold (%)
#define ENABLE_SMART_FALLBACK                                                  \
  false // Set true to generate realistic demo vitals if sensors unplugged

// ── Blue LED Indication Patterns ─────────────────────────────────────────────
enum LedPattern {
  LED_OFF,
  LED_SLOW_BLINK, // 1. Slow Blinking (500ms ON / 500ms OFF) -> BLE Broadcast /
                  // Pairing Mode
  LED_FAST_BLINK, // 2. Fast Blinking (120ms ON / 120ms OFF) -> Connected to
                  // Wi-Fi & Normal Telemetry
  LED_ERR_WIFI_2_BLINKS, // 3. 2 blinks per 2 sec -> Issues connecting to Wi-Fi
                         // using saved credentials
  LED_ERR_FIREBASE_3_BLINKS, // 4. 3 blinks per 2 sec -> Connected to Wi-Fi, but
                             // cannot connect to Firebase
  LED_ERR_SENSOR_4_BLINKS,   // 5. 4 blinks per 2 sec -> MPU6050 Gyro/Sensor
                             // hardware error (I2C disconnected)
  LED_ERR_POWER_5_BLINKS,    // 6. 5 blinks per 2 sec -> Powerbank / Low Voltage
                             // warning (< 3.0V logic)
  LED_SOLID_ON, // 7. Solid ON -> Mobile Phone actively connected over BLE GATT
  LED_EMERGENCY_STROBE // 8. Rapid Double-Strobe -> Fall Detected or SOS Active
};

LedPattern currentLedPattern = LED_SLOW_BLINK;
unsigned long lastWifiRetryMs = 0;

// ── Global Variables & State ─────────────────────────────────────────────────
Preferences preferences;
String currentWifiSSID = "";
String currentWifiPassword = "";
String currentVestId = DEFAULT_VEST_ID;
String currentWorkerId = DEFAULT_WORKER_ID;
String esp32MacAddress = "";
String esp32CleanMac = "";
String esp32SerialNumber = "";
bool isConfigured = false;
bool inProvisioningMode = false;

// BLE Server pointers & buffers
BLEServer *pBleServer = nullptr;
BLECharacteristic *pStatusChar = nullptr;
bool bleDeviceConnected = false;
volatile bool newConfigReceived = false;
volatile bool pendingBlePairingMode = false;
int lastWifiFailReason = 0; // 3 = Auth Failed, 4 = SSID Not Found
String rxSsid = "";
String rxPass = "";
String rxVestId = "";
char rxRawPayload[256] = {0};

// Button hold tracking
unsigned long buttonPressStart = 0;
bool buttonHeld = false;

// Firebase objects
FirebaseData fbdo;
FirebaseAuth auth;
FirebaseConfig config;
bool firebaseReady = false;

// ── u-blox NEO-M8N Multi-GNSS Configuration Structures (UBX Protocol) ───────
void sendUBX(const uint8_t *msg, uint16_t len);
void setupNeoM8nMultiGNSS();
void updateBatteryMeasurement(bool forceImmediate);

// UBX-CFG-GNSS: Configures 32 channels for concurrent GPS + GLONASS + Galileo +
// SBAS Class: 0x06 (CFG), ID: 0x3E (GNSS), Length: 44 bytes (0x2C)
const uint8_t ubxEnableAllGNSS[] = {
    0xB5, 0x62, // Sync chars
    0x06, 0x3E, // Class: CFG (0x06), ID: GNSS (0x3E)
    0x2C, 0x00, // Payload length: 44 bytes
    0x00,       // msgVer: 0
    0x00, 0x20, // numTrkChHw (0), numTrkChUse (32 channels)
    0x05,       // numConfigBlocks: 5 blocks

    // Block 1: GPS (GNSS ID 0)
    0x00, 0x08, 0x10, 0x00, 0x01, 0x00, 0x01,
    0x01, // Enabled, min 8, max 16 ch, L1C/A

    // Block 2: SBAS (GNSS ID 1)
    0x01, 0x01, 0x03, 0x00, 0x01, 0x00, 0x01,
    0x01, // Enabled, min 1, max 3 ch, L1C/A

    // Block 3: Galileo (GNSS ID 2)
    0x02, 0x04, 0x08, 0x00, 0x01, 0x00, 0x01,
    0x01, // Enabled, min 4, max 8 ch, E1

    // Block 4: BeiDou (GNSS ID 3)
    0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    0x01, // Disabled in favor of GLONASS

    // Block 5: GLONASS (GNSS ID 6)
    0x06, 0x08, 0x0E, 0x00, 0x01, 0x00, 0x01,
    0x01 // Enabled, min 8, max 14 ch, L1OF
};

// UBX-CFG-RATE: Set Navigation Update Rate to 1 Hz (1000ms measurement cycle)
const uint8_t ubxRate1Hz[] = {
    0xB5, 0x62, // Sync chars
    0x06, 0x08, // Class: CFG, ID: RATE
    0x06, 0x00, // Length: 6 bytes
    0xE8, 0x03, // measRate: 1000 ms (0x03E8)
    0x01, 0x00, // navRate: 1 cycle
    0x01, 0x00  // timeRef: 1 (GPS time)
};

// UBX-CFG-CFG: Permanently save active configuration to Battery-backed RAM &
// Flash
const uint8_t ubxSaveConfig[] = {
    0xB5, 0x62,             // Sync chars
    0x06, 0x09,             // Class: CFG, ID: CFG
    0x0D, 0x00,             // Length: 13 bytes
    0x00, 0x00, 0x00, 0x00, // clearMask
    0xFF, 0xFF, 0x00, 0x00, // saveMask: Save all sections
    0x00, 0x00, 0x00, 0x00, // loadMask
    0x07 // deviceMask: devBBR (0x01) | devFlash (0x02) | devEEPROM (0x04)
};

// Sensor instances
TinyGPSPlus gps;
HardwareSerial gpsSerial(2);
Adafruit_MPU6050 mpu;
bool mpuOk = false;
MAX30105 particleSensor;
bool maxOk = false;
OneWire oneWire(DS18B20_PIN);
DallasTemperature tempSensor(&oneWire);

// Sensor readings state
double gpsLat = 0.0;
double gpsLng = 0.0;
int gpsSats = 0;
bool gpsFixed = false;
float gpsHDOP = 99.9f;
unsigned long gpsLastFixMs = 0;

// Free Wi-Fi Geolocation Fallback (beaconDB — no API key / no billing required)
double wifiLat = 0.0;
double wifiLng = 0.0;
float wifiAccuracyM = 9999.0f;
bool wifiLocValid = false;
unsigned long wifiLocLastUpdateMs = 0;
bool wifiScanRunning = false;
unsigned long lastWifiGeoAttemptMs = 0;
#define GPS_STALE_TIMEOUT_MS 15000UL    // Fall back to Wi-Fi geo if no fresh GPS fix for 15s
#define WIFI_GEO_INTERVAL_MS 45000UL    // Poll beaconDB at most every 45s when GPS is unavailable
#define WIFI_GEO_MAX_ACCURACY_M 500.0f  // Ignore coarse (>500m) beaconDB guesses

bool fallDetected = false;
bool fallCooldownActive = false;
unsigned long fallTimestamp = 0;
unsigned long lastMovingMs = 0;
volatile bool pendingFallPush = false;
volatile bool pendingFallClear = false;
volatile bool pendingImmediatePush = false;
String motionState = "STATIONARY";
int heartBPM = 0;
int spO2 = 0;
float bodyTempC = 36.6f;
bool sosTriggered = false;
int batteryPercent = 0;
float batteryVoltage = 0.0f;
float filteredBatteryVoltage = 0.0f;
unsigned long lastBatterySampleMs = 0;

// Safety Response & Physical Button (D15) State
String currentSafetyResponse = "NONE";
bool safetyCheckActive = false;
unsigned long safetyCheckStartMs = 0;
unsigned long safetyResponseAckMs = 0;
volatile bool pendingSafetyResponseSync = false;
String safetyResponseToSync = "NONE";
unsigned long d15PressStart = 0;
bool d15LongPressHandled = false;
uint64_t lastVitalLogMinute = 0;

// Dynamic Fall Detection Sensitivity Thresholds (synced from
// /settings/thresholds in RTDB)
volatile float fallFreefallG = 0.65f;
volatile float fallImpactG = 2.8f;
volatile float fallSevereImpactG = 4.5f;

unsigned long lastTempRead = 0;
unsigned long lastPush = 0;
unsigned long lastVestLive = 0;
unsigned long lastPrint = 0;
unsigned long buzzerOffTime = 0;

// MAX30102 Heart Rate buffer & state
const byte RATE_SIZE = 4;
byte rates[RATE_SIZE];
byte rateSpot = 0;
byte rateCount = 0;
long lastBeat = 0;
float beatsPerMinute = 0.0f;
int beatAvg = 0;
long irValue = 0;

// Buzzer & Alarm State
bool alarmActive = false;
unsigned long alarmEndTime = 0;
unsigned long lastAlarmToggleMs = 0;
bool alarmBuzzerState = false;

// ── Forward Declarations ─────────────────────────────────────────────────────
void startBleProvisioning();
void stopBleProvisioning();
bool attemptWiFiConnection(const String &ssid, const String &pass,
                           int timeoutSec = 15);
void initFirebaseService();
void loadStoredConfiguration();
void checkResetTriggers();
void readMPU6050();
void readHeartRate();
void readBodyTemp();
void checkSOS();
void checkVitalEmergency();
void updateBuzzerAndLeds();
void startEmergencyAlarm(unsigned long durationMs = 10000);
void stopEmergencyAlarm();
void beepShort(unsigned long durationMs);
void triggerBuzzer(int beeps);
void pushReadingToFirebase(bool isFallEvent = false);
void pushVestLiveToFirebase();
void pushVitalLogToFirebase();
void checkRemoteSafetyResponse();
void checkRemoteFallThresholds();
void updateWifiGeolocationFallback();
void checkRemoteWifiCommand();
void syncOnlinePresenceToFirestore(bool isOnline = true);
void firebaseCloudTask(void *pvParameters);
void printStatus();
uint64_t getEpochMillis();
float calcSpO2(long red, long ir);
String extractJsonValue(const String &json, const String &key);

// ── Lightweight JSON Extractor (Zero External Dependencies)
// ───────────────────
String extractJsonValue(const String &json, const String &key) {
  int keyIndex = json.indexOf("\"" + key + "\"");
  if (keyIndex == -1)
    return "";

  int colonIndex = json.indexOf(':', keyIndex);
  if (colonIndex == -1)
    return "";

  int firstQuote = json.indexOf('"', colonIndex);
  if (firstQuote == -1)
    return "";

  int secondQuote = json.indexOf('"', firstQuote + 1);
  if (secondQuote == -1)
    return "";

  return json.substring(firstQuote + 1, secondQuote);
}

// ── Non-Blocking Blue LED Indication Controller ──────────────────────────────
void setLedPattern(LedPattern pattern) { currentLedPattern = pattern; }

void updateLedIndicator() {
  unsigned long now = millis();
  bool ledState = false;

  // Emergency takes highest priority (rapid emergency strobe)
  if (fallDetected || sosTriggered || alarmActive) {
    unsigned long phase = now % 500;
    ledState = (phase < 60) || (phase >= 120 && phase < 180);
    digitalWrite(ONBOARD_LED_PIN, ledState ? HIGH : LOW);
    return;
  }

  // Active BLE GATT connection from phone
  if (bleDeviceConnected && inProvisioningMode) {
    digitalWrite(ONBOARD_LED_PIN,
                 HIGH); // Solid ON when mobile app is actively connected
    return;
  }

  switch (currentLedPattern) {
  case LED_SOLID_ON:
    ledState = true;
    break;

  case LED_SLOW_BLINK:
    // Slow Blinking: 500ms ON / 500ms OFF (1 Hz) -> BLE Broadcast / Pairing
    // Mode
    ledState = (now / 500) % 2 == 0;
    break;

  case LED_FAST_BLINK:
    // Fast Blinking: 120ms ON / 120ms OFF -> Connected to Wi-Fi & streaming
    ledState = (now / 120) % 2 == 0;
    break;

  case LED_ERR_WIFI_2_BLINKS: {
    // 2 blinks per 2 seconds (Wi-Fi connection error / router unreachable)
    unsigned long phase = now % 2000;
    ledState = (phase < 150) || (phase >= 350 && phase < 500);
    break;
  }

  case LED_ERR_FIREBASE_3_BLINKS: {
    // 3 blinks per 2 seconds (Wi-Fi connected, but Firebase connection/auth
    // failed)
    unsigned long phase = now % 2000;
    ledState = (phase < 150) || (phase >= 300 && phase < 450) ||
               (phase >= 600 && phase < 750);
    break;
  }

  case LED_ERR_SENSOR_4_BLINKS: {
    // 4 blinks per 2 seconds (MPU6050 Gyro/Sensor I2C error / unplugged)
    unsigned long phase = now % 2000;
    ledState = (phase < 120) || (phase >= 240 && phase < 360) ||
               (phase >= 480 && phase < 600) || (phase >= 720 && phase < 840);
    break;
  }

  case LED_ERR_POWER_5_BLINKS: {
    // 5 blinks per 2 seconds (Brownout / Powerbank voltage sag warning)
    unsigned long phase = now % 2000;
    ledState = (phase < 100) || (phase >= 200 && phase < 300) ||
               (phase >= 400 && phase < 500) || (phase >= 600 && phase < 700) ||
               (phase >= 800 && phase < 900);
    break;
  }

  case LED_OFF:
  default:
    ledState = false;
    break;
  }

  digitalWrite(ONBOARD_LED_PIN, ledState ? HIGH : LOW);
}

// ── BLE Server Callbacks ─────────────────────────────────────────────────────
class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *pServer) {
    bleDeviceConnected = true;
    stopEmergencyAlarm();
    digitalWrite(
        BUZZER_PIN,
        LOW); // Ensure D25 buzzer stays completely silent on BLE connection
    buzzerOffTime = 0;
    Serial.println("\n[BLE] >>> Mobile App connected over Bluetooth! <<<");
  }

  void onDisconnect(BLEServer *pServer) {
    bleDeviceConnected = false;
    stopEmergencyAlarm();
    digitalWrite(BUZZER_PIN, LOW);
    buzzerOffTime = 0;
    Serial.println("[BLE] Mobile App disconnected.");
    if (inProvisioningMode && pServer) {
      delay(100);
      BLEDevice::startAdvertising();
      Serial.println("[BLE] Re-advertising for BeVest App connection...");
    }
  }
};

// ── BLE Config Characteristic Callbacks ──────────────────────────────────────
// Keep onWrite minimal (zero Arduino String / Serial heap work on Bluedroid's
// small BTC task stack); full JSON parsing and NVS saving run safely in loop().
class ConfigCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *pCharacteristic) {
    auto val = pCharacteristic->getValue();
    if (val.length() > 0) {
      size_t copyLen = val.length();
      if (copyLen >= sizeof(rxRawPayload)) {
        copyLen = sizeof(rxRawPayload) - 1;
      }
      memcpy(rxRawPayload, val.c_str(), copyLen);
      rxRawPayload[copyLen] = '\0';
      newConfigReceived = true;
    }
  }
};

// ── Setup ────────────────────────────────────────────────────────────────────
void setup() {
  Serial.begin(115200);
  delay(600);

  // Configure IO pins
  pinMode(SOS_BUTTON_PIN, INPUT_PULLUP);
  pinMode(ONBOARD_BOOT_BUTTON, INPUT_PULLUP);
  pinMode(ONBOARD_LED_PIN, OUTPUT);
  pinMode(BUZZER_PIN, OUTPUT);
  digitalWrite(ONBOARD_LED_PIN, LOW);
  digitalWrite(BUZZER_PIN, LOW);

  // 0. Disable brownout reset during powerbank inrush & protect credentials
  WRITE_PERI_REG(RTC_CNTL_BROWN_OUT_REG, 0);

  bool forceBleOnBoot = (rtcForceBlePairing == 1);
  rtcForceBlePairing = 0;

  esp_reset_reason_t rstReason = esp_reset_reason();
  if (forceBleOnBoot || rstReason == ESP_RST_POWERON ||
      rstReason == ESP_RST_BROWNOUT) {
    // Clean BLE-switch reboot or power-up inrush: NEVER wipe credentials!
    rtcDoubleTapFlag = 0;
  } else if (rtcDoubleTapFlag == 1) {
    rtcDoubleTapFlag = 0;
    Serial.println("\n[RESET] ⚡ Double-press of EN (RST) button detected!");
    Serial.println(
        "[RESET] Wiping saved Wi-Fi credentials and entering Pairing Mode...");
    preferences.begin("bevest", false);
    preferences.clear();
    preferences.end();
  } else {
    // Arm double-tap window for 2.5 seconds
    rtcDoubleTapFlag = 1;
  }

  // 1. Read hardware MAC address from WiFi radio (keep modem sleep ON until BLE
  // is not needed, since ESP-IDF aborts if BLE starts while
  // WiFi.setSleep(false))
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(true);
  delay(120);

  esp32MacAddress = WiFi.macAddress();
  esp32CleanMac = esp32MacAddress;
  esp32CleanMac.replace(":", "");
  esp32CleanMac.toUpperCase();
  esp32SerialNumber = String("BV-SN-") + esp32CleanMac;

  Serial.println("\n=======================================================");
  Serial.println("  BeVest — Smart Wearable IoT Vest System");
  Serial.printf("  Hardware MAC : %s (Clean: %s)\n", esp32MacAddress.c_str(),
                esp32CleanMac.c_str());
  Serial.printf("  Serial Number: %s\n", esp32SerialNumber.c_str());
  Serial.println("=======================================================\n");

  // 2. Load stored credentials from NVS (Preferences)
  loadStoredConfiguration();

  // 3. Initialize u-blox NEO-M8N Multi-GNSS (HardwareSerial 2: RX=GPIO16,
  // TX=GPIO17)
  gpsSerial.setRxBufferSize(2048);
  gpsSerial.begin(9600, SERIAL_8N1, GPS_RX_PIN, GPS_TX_PIN);
  Serial.printf(
      "[GNSS]    NEO-M8N UART2 active at 9600 baud (RX=GPIO%d, TX=GPIO%d)\n",
      GPS_RX_PIN, GPS_TX_PIN);
  setupNeoM8nMultiGNSS();

  // 4. Initialize I2C Bus for MPU6050 & MAX30102
  Wire.setPins(I2C_SDA_PIN, I2C_SCL_PIN);
  Wire.begin(I2C_SDA_PIN, I2C_SCL_PIN);
  Wire.setTimeOut(25); // Prevent I2C bus lockup if jumper wires wiggle during
                       // motion/fall testing
  delay(100);

  // MPU6050 IMU
  mpuOk = mpu.begin();
  if (mpuOk) {
    mpu.setAccelerometerRange(MPU6050_RANGE_8_G);
    mpu.setGyroRange(MPU6050_RANGE_500_DEG);
    mpu.setFilterBandwidth(MPU6050_BAND_21_HZ);
    Serial.println("[MPU6050] OK — Motion & Fall Detector Ready");
  } else {
    Serial.println("[MPU6050] ⚠️ Not detected (check SDA=21, SCL=22)");
    setLedPattern(LED_ERR_SENSOR_4_BLINKS);
  }

  // MAX30102 Heart Rate Sensor (Configured with verified 0x57 / Standard I2C /
  // 0x0A Red / 0x1F IR)
  if (particleSensor.begin(Wire, I2C_SPEED_STANDARD, 0x57)) {
    particleSensor.setup();
    particleSensor.setPulseAmplitudeRed(0x0A);
    particleSensor.setPulseAmplitudeIR(0x1F);
    particleSensor.setPulseAmplitudeGreen(0);
    memset(rates, 0, sizeof(rates));
    maxOk = true;
    Serial.println("[MAX30102] OK — Detected successfully! Place your finger "
                   "on the sensor.");
  } else {
    Serial.println("[MAX30102] ⚠️ Initialization failed on I2C bus (0x57)");
  }

  // DS18B20 Body Temperature Sensor
  pinMode(DS18B20_PIN, INPUT_PULLUP);
  tempSensor.begin();
  tempSensor.setWaitForConversion(false);
  tempSensor.requestTemperatures();
  Serial.printf("[DS18B20] Initialized on OneWire GPIO%d\n", DS18B20_PIN);

  // Battery SoC ADC (100k/100k Divider on GPIO 35 / ADC1_CH7)
  pinMode(BATTERY_ADC_PIN, INPUT);
  analogReadResolution(12);
  analogSetPinAttenuation(BATTERY_ADC_PIN, ADC_11db);
  updateBatteryMeasurement(true);
  Serial.printf("[BATTERY] Initialized on GPIO%d (ADC1_CH7) — %.2fV (%d%%)\n",
                BATTERY_ADC_PIN, batteryVoltage, batteryPercent);

  // 5. Connect to Saved Wi-Fi or Start In-App BLE Pairing Mode
  if (forceBleOnBoot) {
    Serial.println("[PROV]    🔵 Clean reboot into Bluetooth Pairing Mode "
                   "(waiting for new Wi-Fi credentials)...");
    setLedPattern(LED_SLOW_BLINK); // Slow Blinking = BLE Broadcast
    startBleProvisioning();
  } else if (isConfigured && currentWifiSSID.length() > 0) {
    Serial.printf("[WiFi]    Saved network found: \"%s\". Connecting...\n",
                  currentWifiSSID.c_str());
    bool connected =
        attemptWiFiConnection(currentWifiSSID, currentWifiPassword, 10);
    if (connected) {
      setLedPattern(LED_FAST_BLINK); // Fast Blinking = Connected to Wi-Fi
      initFirebaseService();
    } else {
      Serial.println(
          "[WiFi]    ⚠️ Could not connect to saved network on power-up.");
      Serial.println("[BLE]     Automatically turning ON Bluetooth Pairing "
                     "Mode so Wi-Fi can be changed...");
      WiFi.setAutoReconnect(false);
      WiFi.disconnect(false, true);
      delay(100);
      setLedPattern(LED_ERR_WIFI_2_BLINKS); // 2 blinks per 2 sec = Wi-Fi issue
                                            // + BLE active
      startBleProvisioning();
    }
  } else {
    Serial.println("[PROV]    No saved Wi-Fi found. Entering BLE Pairing Mode "
                   "out of the box...");
    setLedPattern(LED_SLOW_BLINK); // Slow Blinking = BLE Broadcast
    startBleProvisioning();
  }

  // 6. Start Background FreeRTOS Task for Firebase Cloud Sync only when NOT in
  // BLE Pairing Mode (saves 16KB DRAM while BLE is active; after BLE saves new
  // Wi-Fi, ESP32 reboots cleanly into full Wi-Fi + Firebase mode).
  // Run at tskIDLE_PRIORITY (0) on Core 0 so FreeRTOS time-slicing always lets
  // IDLE0 reset the CPU 0 Task Watchdog during slow TLS / Firebase waits.
  if (!inProvisioningMode) {
    xTaskCreatePinnedToCore(firebaseCloudTask, "FirebaseCloudTask", 16384, NULL,
                            tskIDLE_PRIORITY, NULL, 0);
  }
}

// ── Main Loop ────────────────────────────────────────────────────────────────
void loop() {
  // Check for button reset triggers (BOOT button held for 3s)
  checkResetTriggers();

  // Check if Cloud or Wi-Fi failure requested switching into BLE Pairing Mode
  if (pendingBlePairingMode) {
    pendingBlePairingMode = false;
    stopEmergencyAlarm();
    digitalWrite(BUZZER_PIN, LOW);
    buzzerOffTime = 0;
    // Cleanly reboot straight into BLE Pairing Mode so BT controller RAM &
    // heap are 100% fresh (BLEDevice::deinit(true) releases BT RAM until reboot)
    Serial.println("[BLE]     Rebooting cleanly into Bluetooth Pairing Mode...");
    rtcForceBlePairing = 1;
    Serial.flush();
    delay(150);
    ESP.restart();
  }

  // Always service non-blocking Blue LED indicator
  updateLedIndicator();

  // ── Provisioning Mode Handler (No time limit, silent buzzer) ──
  if (inProvisioningMode) {
    // Guarantee buzzer never beeps while in or connected to Bluetooth mode
    stopEmergencyAlarm();
    digitalWrite(BUZZER_PIN, LOW);
    buzzerOffTime = 0;

    if (newConfigReceived) {
      newConfigReceived = false;
      String rxValue = String(rxRawPayload);
      memset(rxRawPayload, 0, sizeof(rxRawPayload));

      Serial.printf("\n[BLE] Received Configuration Payload:\n%s\n",
                    rxValue.c_str());

      // 1. Try JSON format: {"ssid":"...","pass":"...","vestId":"..."}
      rxSsid = extractJsonValue(rxValue, "ssid");
      rxPass = extractJsonValue(rxValue, "pass");
      rxVestId = extractJsonValue(rxValue, "vestId");

      // 2. Semicolon fallback: "SSID;PASSWORD;VEST_ID"
      if (rxSsid.length() == 0 && rxValue.indexOf(';') != -1) {
        int firstSemi = rxValue.indexOf(';');
        int secondSemi = rxValue.indexOf(';', firstSemi + 1);
        rxSsid = rxValue.substring(0, firstSemi);
        if (secondSemi != -1) {
          rxPass = rxValue.substring(firstSemi + 1, secondSemi);
          rxVestId = rxValue.substring(secondSemi + 1);
        } else {
          rxPass = rxValue.substring(firstSemi + 1);
        }
      }

      rxSsid.trim();
      rxPass.trim();
      rxVestId.trim();

      // Validate SSID & WPA password length before saving
      if (rxSsid.length() == 0 || rxSsid.length() > 32 ||
          (rxPass.length() > 0 &&
           (rxPass.length() < 8 || rxPass.length() > 63))) {
        Serial.println("[PROV] ❌ Invalid Wi-Fi credentials format (SSID or "
                       "password length invalid).");
        setLedPattern(LED_ERR_WIFI_2_BLINKS);
        if (pStatusChar) {
          pStatusChar->setValue("3");
          pStatusChar->notify();
        }
        delay(10);
        return;
      }

      // Save credentials to NVS FIRST — never start Wi-Fi while BLE is still
      // holding ~70KB DRAM (running BLE + Wi-Fi simultaneously causes OOM/reset
      // before credentials get saved).
      preferences.begin("bevest", false);
      preferences.putString("ssid", rxSsid);
      preferences.putString("pass", rxPass);
      if (rxVestId.length() > 0) {
        preferences.putString("vestId", rxVestId);
        currentVestId = rxVestId;
      }
      preferences.putBool("configured", true);
      preferences.end();

      currentWifiSSID = rxSsid;
      currentWifiPassword = rxPass;
      isConfigured = true;

      Serial.printf("[PROV] ✅ Saved new Wi-Fi \"%s\" to NVS Flash!\n",
                    rxSsid.c_str());

      // Notify App: 2 = Credentials Saved & Confirmed
      if (pStatusChar) {
        for (int i = 0; i < 3; i++) {
          pStatusChar->setValue("2");
          pStatusChar->notify();
          delay(150);
        }
      }

      delay(400); // Ensure BLE notification is delivered before clean reboot

      Serial.println(
          "[PROV] 🔄 Rebooting cleanly with 100% free RAM to join new Wi-Fi...");
      rtcForceBlePairing = 0;
      rtcDoubleTapFlag = 0;
      Serial.flush();
      delay(150);
      ESP.restart();
    }
    delay(10);
    return; // Do not execute telemetry loop while in provisioning mode
  }

  updateBuzzerAndLeds();

  // ── Normal Telemetry Operation ──
  // 1. Process NEO-M8N Multi-GNSS NMEA stream ($GNGGA, $GNRMC, $GPGSV, $GLGSV,
  // etc.)
  static bool gnssTalkerLogged = false;
  while (gpsSerial.available() > 0) {
    char c = gpsSerial.read();

    // Diagnostic: Detect first occurrence of multi-GNSS talker ID ($GN...)
    if (!gnssTalkerLogged) {
      static char prefixBuf[6];
      static int pIdx = 0;
      if (c == '$')
        pIdx = 0;
      if (pIdx < 5)
        prefixBuf[pIdx++] = c;
      if (pIdx == 5) {
        prefixBuf[5] = '\0';
        if (strncmp(prefixBuf, "$GN", 3) == 0) {
          Serial.println("[GNSS]    🛰️ Verified: Multi-GNSS NMEA stream active "
                         "($GNGGA / $GNRMC)!");
          gnssTalkerLogged = true;
        }
      }
    }

    if (gps.encode(c)) {
      if (gps.satellites.isValid()) {
        gpsSats = (int)gps.satellites.value();
      }
      if (gps.hdop.isValid()) {
        gpsHDOP = (float)gps.hdop.hdop();
      }
      if (gps.location.isValid() && gps.location.isUpdated() &&
          gps.location.age() < 5000 &&
          (fabs(gps.location.lat()) > 0.0001 ||
           fabs(gps.location.lng()) > 0.0001)) {
        gpsLat = gps.location.lat();
        gpsLng = gps.location.lng();
        gpsFixed = true;
        gpsLastFixMs = millis();
      }
    }
  }

  // Mark GPS stale if no fresh satellite fix has arrived for > 15s (enables Wi-Fi fallback)
  if (gpsFixed && (millis() - gpsLastFixMs > GPS_STALE_TIMEOUT_MS)) {
    gpsFixed = false;
  }

  // 2. Read Physical Sensors
  readMPU6050();
  readHeartRate();
  readBodyTemp();
  updateBatteryMeasurement(false);
  checkSOS();
  checkVitalEmergency();
  updateBuzzerAndLeds();

  const unsigned long now = millis();

  // 3. Periodic Serial Monitor Summary (Non-blocking in main loop)
  if (now - lastPrint >= 4000) {
    lastPrint = now;
    printStatus();
  }

  // 4. Monitor Wi-Fi & Firebase connection health for Blue LED diagnostics
  if (WiFi.status() != WL_CONNECTED) {
    setLedPattern(LED_ERR_WIFI_2_BLINKS); // 2 blinks per 2 sec
  } else if (!Firebase.ready()) {
    setLedPattern(LED_ERR_FIREBASE_3_BLINKS); // 3 blinks per 2 sec
  } else if (!mpuOk) {
    setLedPattern(LED_ERR_SENSOR_4_BLINKS); // 4 blinks per 2 sec
  } else {
    setLedPattern(
        LED_FAST_BLINK); // Fast Blinking = Connected to Wi-Fi & Streaming
  }

  delay(5);
}

// ── u-blox UBX Binary Protocol Helper
// ───────────────────────────────────────── Calculates 16-bit Fletcher checksum
// (RFC 1145) for UBX binary frames
void sendUBX(const uint8_t *msg, uint16_t len) {
  uint8_t ck_a = 0, ck_b = 0;
  for (uint16_t i = 2; i < len; i++) {
    ck_a += msg[i];
    ck_b += ck_a;
  }
  gpsSerial.write(msg, len);
  gpsSerial.write(ck_a);
  gpsSerial.write(ck_b);
  gpsSerial.flush();
}

void setupNeoM8nMultiGNSS() {
  Serial.println("[GNSS]    Configuring NEO-M8N for Multi-GNSS (GPS + GLONASS "
                 "+ Galileo + SBAS)...");
  delay(120);
  sendUBX(ubxEnableAllGNSS, sizeof(ubxEnableAllGNSS));
  delay(120);
  sendUBX(ubxRate1Hz, sizeof(ubxRate1Hz));
  delay(120);
  sendUBX(ubxSaveConfig, sizeof(ubxSaveConfig));
  delay(100);
  Serial.println("[GNSS]    Multi-GNSS configuration transmitted and committed "
                 "to non-volatile memory.");
}

// ── NVS Configuration Loader ─────────────────────────────────────────────────
void loadStoredConfiguration() {
  preferences.begin("bevest", true); // Read-only
  isConfigured = preferences.getBool("configured", false);
  currentWifiSSID = preferences.getString("ssid", "");
  currentWifiPassword = preferences.getString("pass", "");
  currentVestId = preferences.getString("vestId", DEFAULT_VEST_ID);
  currentWorkerId = preferences.getString("workerId", DEFAULT_WORKER_ID);
  preferences.end();

  Serial.printf("[NVS]     Configured: %s | Vest ID: %s | Saved SSID: \"%s\"\n",
                isConfigured ? "YES" : "NO", currentVestId.c_str(),
                currentWifiSSID.c_str());
}

// ── Start BLE Provisioning Server ────────────────────────────────────────────
void startBleProvisioning() {
  inProvisioningMode = true;
  stopEmergencyAlarm();
  digitalWrite(BUZZER_PIN, LOW);
  buzzerOffTime = 0;

  if (pBleServer != nullptr) {
    BLEDevice::startAdvertising();
    Serial.println(
        "[BLE]     Re-advertising existing BLE Provisioning Service...");
    return;
  }

  // Turn off Wi-Fi before initializing BLE to avoid ESP-IDF Wi-Fi/BLE
  // coexistence abort() and free ~40KB of heap for the BLE stack
  WiFi.setAutoReconnect(false);
  WiFi.disconnect(false, true);
  WiFi.mode(WIFI_OFF);
  delay(120);

  // Advertised Name: BEVEST-<CLEAN_MAC> (e.g. BEVEST-246F28B49C12)
  String bleName = String("BEVEST-") + esp32CleanMac;
  Serial.printf("[BLE]     Starting BLE Provisioning Service...\n");
  Serial.printf("[BLE]     Broadcasting Name: \"%s\"\n", bleName.c_str());

  BLEDevice::init(bleName.c_str());
  BLEDevice::setMTU(
      512); // Support high-speed unfragmented configuration payloads
  pBleServer = BLEDevice::createServer();
  pBleServer->setCallbacks(new ServerCallbacks());

  BLEService *pService = pBleServer->createService(SERVICE_UUID);

  // Config Characteristic (Write + Write Without Response)
  BLECharacteristic *pConfigChar = pService->createCharacteristic(
      CONFIG_CHAR_UUID,
      BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  pConfigChar->setCallbacks(new ConfigCallbacks());

  // Status Characteristic (Read / Notify)
  pStatusChar = pService->createCharacteristic(
      STATUS_CHAR_UUID,
      BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY);
  pStatusChar->addDescriptor(new BLE2902());
  pStatusChar->setValue("0"); // 0 = Idle / Waiting

  pService->start();

  BLEAdvertising *pAdvertising = BLEDevice::getAdvertising();
  pAdvertising->addServiceUUID(SERVICE_UUID);
  pAdvertising->setScanResponse(true);
  pAdvertising->setMinPreferred(0x06);
  pAdvertising->setMinPreferred(0x12);
  BLEDevice::startAdvertising();

  Serial.println("[BLE]     ✅ Waiting for BeVest Mobile App to pair...");
  digitalWrite(BUZZER_PIN, LOW);
}

// ── Stop BLE Provisioning Server ─────────────────────────────────────────────
void stopBleProvisioning() {
  inProvisioningMode = false;
  bleDeviceConnected = false;
  Serial.println(
      "[BLE]     De-initializing BLE radio to reclaim heap memory...");
  BLEDevice::deinit(true); // Reclaims ~60KB of heap
  pBleServer = nullptr;
  pStatusChar = nullptr;
  // Safe to disable Wi-Fi modem sleep now that BLE is shut down
  if (WiFi.status() == WL_CONNECTED) {
    WiFi.setSleep(false);
    WiFi.setTxPower(WIFI_POWER_19_5dBm);
  }
}

// ── Attempt Wi-Fi Connection ─────────────────────────────────────────────────
bool attemptWiFiConnection(const String &ssid, const String &pass,
                           int timeoutSec) {
  lastWifiFailReason = 3;
  WiFi.persistent(false);
  WiFi.setAutoReconnect(false);
  WiFi.mode(WIFI_STA);
  // ESP-IDF requires Wi-Fi modem sleep ON whenever BLE is still active;
  // also cap TX power to 11 dBm during BLE+Wi-Fi coexistence to prevent
  // power spikes/resets before new credentials are saved to NVS.
  WiFi.setSleep(inProvisioningMode ? true : false);
  WiFi.setTxPower(inProvisioningMode ? WIFI_POWER_11dBm : WIFI_POWER_19_5dBm);

  // Cleanly stop any ongoing STA connection attempt to prevent "wifi:sta is
  // connecting, return error"
  WiFi.disconnect(false, true);
  delay(200);

  WiFi.begin(ssid.c_str(), pass.c_str());

  Serial.printf("[WiFi]    Connecting to \"%s\"", ssid.c_str());
  int waited = 0;
  int maxSlices = timeoutSec * 4; // 250ms per slice
  bool sawNoSsid = false;
  while (WiFi.status() != WL_CONNECTED && waited < maxSlices) {
    delay(250);
    wl_status_t st = WiFi.status();
    if (st == WL_NO_SSID_AVAIL) {
      sawNoSsid = true;
      // If SSID is not found after 5 seconds of scanning all channels, fail
      // fast
      if (waited >= 20)
        break;
    } else if (st == WL_CONNECT_FAILED) {
      lastWifiFailReason = 3;
      break;
    }
    if (waited % 2 == 0)
      Serial.print(".");
    waited++;
  }
  Serial.println();

  if (WiFi.status() == WL_CONNECTED) {
    Serial.printf("[WiFi]    ✅ Connected! IP: %s\n",
                  WiFi.localIP().toString().c_str());
    return true;
  }

  // Stop STA connection attempts immediately so radio is free for BLE
  WiFi.setAutoReconnect(false);
  WiFi.disconnect(false, true);
  delay(150);

  if (sawNoSsid) {
    lastWifiFailReason = 4; // SSID Not Found
  } else {
    lastWifiFailReason = 3; // Invalid Password / Auth Failed
  }
  return false;
}

// ── Initialize Firebase Realtime Database
// ─────────────────────────────────────
void initFirebaseService() {
  // Sync Time via NTP
  configTime(0, 0, "pool.ntp.org", "time.google.com");
  struct tm timeinfo;
  Serial.print("[NTP]     Syncing UTC time");
  for (int i = 0; i < 10 && !getLocalTime(&timeinfo, 300); i++) {
    Serial.print(".");
    delay(150);
  }
  Serial.println(" Done");

  // Configure Firebase Client
  config.api_key = FIREBASE_API_KEY;
  config.database_url = FIREBASE_DATABASE_URL;
  config.token_status_callback = tokenStatusCallback;
  config.timeout.serverResponse = 5 * 1000;
  config.timeout.socketConnection = 5 * 1000;

  // Authenticate using the shared BeVest device account (no anonymous user
  // creation)
  Serial.printf("[Firebase] 🔐 Signing in as shared device account (%s)...\n",
                DEVICE_EMAIL);
  auth.user.email = DEVICE_EMAIL;
  auth.user.password = DEVICE_PASSWORD;

  Firebase.begin(&config, &auth);
  Firebase.reconnectWiFi(false); // Managed explicitly to avoid "wifi:sta is
                                 // connecting" conflicts and allow BLE fallback
  fbdo.setBSSLBufferSize(4096, 2048);
  fbdo.setResponseSize(2048);

  Serial.print("[Firebase] Authenticating");
  unsigned long t0 = millis();
  while (!Firebase.ready() && millis() - t0 < 15000) {
    delay(200);
    Serial.print(".");
  }
  Serial.println();

  if (Firebase.ready()) {
    firebaseReady = true;
    Serial.println("[Firebase] ✅ Cloud Connected & Ready to Stream!");

    // Auto-detect vest ID mapped to this ESP32 hardware MAC address
    String macMappingPath = String("/macToVest/") + esp32CleanMac;
    if (Firebase.getString(fbdo, macMappingPath.c_str())) {
      String mappedId = fbdo.stringData();
      if (mappedId.length() > 0 && mappedId != "null" &&
          mappedId != currentVestId) {
        currentVestId = mappedId;
        Serial.printf("[SYNC] 🎯 Auto-detected Vest ID from Hardware MAC: %s\n",
                      currentVestId.c_str());
        preferences.begin("bevest", false);
        preferences.putString("vestId", currentVestId);
        preferences.end();
      }
    }

    // Immediately sync assigned worker from Firebase Realtime Database
    String path = String("/vestsLive/") + currentVestId;
    String assigned = "";
    if (Firebase.getString(fbdo, path + "/assignedWorkerId")) {
      assigned = fbdo.stringData();
    }
    if ((assigned.length() == 0 || assigned == "null") &&
        Firebase.getString(fbdo, (String("/vestsLiveByMac/") + esp32CleanMac +
                                  "/assignedWorkerId")
                                     .c_str())) {
      assigned = fbdo.stringData();
    }
    if (assigned.length() > 0 && assigned != "null" &&
        assigned != currentWorkerId) {
      currentWorkerId = assigned;
      Serial.printf("[SYNC] ✅ Assigned to worker: %s\n",
                    currentWorkerId.c_str());
      preferences.begin("bevest", false);
      preferences.putString("workerId", currentWorkerId);
      preferences.end();
    }
    pushVestLiveToFirebase();
    syncOnlinePresenceToFirestore(true);
    Serial.printf(
        "[PRESENCE] 🟢 %s is ONLINE in Realtime DB & Cloud Firestore\n",
        currentVestId.c_str());
  } else {
    Serial.println("[Firebase] ⚠️ Auth in progress. Will retry automatically.");
  }
}

// ── Reset Triggers (On-Board BOOT Button GPIO 0 held 3s)
// ──────────────────────
void checkResetTriggers() {
  // Disarm EN double-press window after 2.5 seconds of normal boot
  if (rtcDoubleTapFlag == 1 && millis() > 2500) {
    rtcDoubleTapFlag = 0;
  }

  // Check ONLY on-board BOOT button (GPIO 0). Physical button on D15 (GPIO 15)
  // is independent!
  bool buttonPressed = (digitalRead(ONBOARD_BOOT_BUTTON) == LOW);

  if (buttonPressed) {
    if (buttonPressStart == 0) {
      buttonPressStart = millis();
      buttonHeld = false;
    } else if (!buttonHeld && (millis() - buttonPressStart >= 3000)) {
      buttonHeld = true;
      Serial.println(
          "\n[RESET]   ⚠️ Factory Reset Triggered (BOOT Button GPIO0 held 3s)!");
      stopEmergencyAlarm();
      digitalWrite(BUZZER_PIN, LOW);

      syncOnlinePresenceToFirestore(false);
      Firebase.setBool(fbdo, String("/vestsLive/") + currentVestId + "/online",
                       false);

      preferences.begin("bevest", false);
      preferences.clear();
      preferences.end();
      Serial.println("[RESET]   Wi-Fi credentials cleared. Restarting into "
                     "Pairing Mode...");
      delay(800);
      ESP.restart();
    }
  } else {
    buttonPressStart = 0;
    buttonHeld = false;
  }
}

// ── Background FreeRTOS Task for Non-Blocking Firebase Cloud Sync ────────────
void firebaseCloudTask(void *pvParameters) {
  unsigned long lastWifiRetry = 0;
  unsigned long lastFbRetry = 0;

  for (;;) {
    if (inProvisioningMode || !isConfigured) {
      vTaskDelay(pdMS_TO_TICKS(200));
      continue;
    }

    unsigned long now = millis();

    // 1. Wi-Fi Connection Loss / Error -> Try 1 clean reconnect, then
    // automatically turn ON BLE Mode
    if (WiFi.status() != WL_CONNECTED) {
      Serial.printf("\n[WiFi] ⚠️ Wi-Fi connection lost or error. Attempting "
                    "quick reconnect to \"%s\"...\n",
                    currentWifiSSID.c_str());
      if (attemptWiFiConnection(currentWifiSSID, currentWifiPassword, 8)) {
        Serial.println("[WiFi] ✅ Reconnected to Wi-Fi!");
        setLedPattern(LED_FAST_BLINK);
      } else {
        Serial.println(
            "[WiFi] ❌ Could not connect to Wi-Fi. Automatically turning ON "
            "BLE Pairing Mode so Wi-Fi can be changed via Bluetooth!");
        inProvisioningMode = true;
        pendingBlePairingMode = true;
      }
      vTaskDelay(pdMS_TO_TICKS(200));
      continue;
    }

    // 2. Firebase Auto-Reconnect
    if (!Firebase.ready()) {
      if (now - lastFbRetry > 8000) {
        lastFbRetry = now;
        Serial.println("[Firebase] Re-authenticating session...");
        Firebase.begin(&config, &auth);
      }
      vTaskDelay(pdMS_TO_TICKS(200));
      continue;
    }

    // 3. Immediate Fall Event Push (Holds fallDetected:true until
    // FALL_COOLDOWN_MS completes)
    if (pendingFallPush) {
      pendingFallPush = false;
      lastPush = now;
      pushReadingToFirebase(true);
    }

    // 4. Clear Fall Flag on Cooldown Completion
    if (pendingFallClear) {
      pendingFallClear = false;
      Firebase.setBool(
          fbdo, String("/vestsLive/") + currentVestId + "/fallDetected", false);
      Firebase.setBool(
          fbdo, String("/vestsLiveByMac/") + esp32CleanMac + "/fallDetected",
          false);
      pushReadingToFirebase(false);
    }

    // 5. Immediate Safety Response / Worker Trigger State Sync
    if (pendingSafetyResponseSync) {
      pendingSafetyResponseSync = false;
      String stateToWrite = safetyResponseToSync;
      Firebase.setString(
          fbdo,
          (String("/vestsLive/") + currentVestId + "/safetyResponse").c_str(),
          stateToWrite);
      Firebase.setString(
          fbdo,
          (String("/liveReadingsByVest/") + currentVestId + "/safetyResponse")
              .c_str(),
          stateToWrite);
      Firebase.setString(
          fbdo,
          (String("/vestsLiveByMac/") + esp32CleanMac + "/safetyResponse")
              .c_str(),
          stateToWrite);
      Firebase.setString(
          fbdo,
          (String("/liveReadings/") + currentWorkerId + "/safetyResponse")
              .c_str(),
          stateToWrite);
      lastPush = now;
      pendingImmediatePush = false;
      pushReadingToFirebase(false);
    }

    // 6. Poll Incoming Safety Response Check from SSO App BEFORE pushing
    // telemetry (every 1.2s)
    static unsigned long lastSafetyCmdCheck = 0;
    if (!pendingSafetyResponseSync && (now - lastSafetyCmdCheck >= 1200)) {
      lastSafetyCmdCheck = now;
      checkRemoteSafetyResponse();
      vTaskDelay(pdMS_TO_TICKS(15));
    }

    // 7. Immediate Vital / SOS Push or Periodic Telemetry Push
    if (pendingImmediatePush || (now - lastPush >= PUSH_INTERVAL_MS)) {
      pendingImmediatePush = false;
      lastPush = now;
      pushReadingToFirebase(false);
      vTaskDelay(pdMS_TO_TICKS(15));
    }

    // 8. Push 1-Minute Heart Rate & Body Temperature Log
    uint64_t epochMs = getEpochMillis();
    uint64_t currentMinute = epochMs / 60000ULL;
    if (currentMinute > 28000000ULL && currentMinute != lastVitalLogMinute) {
      lastVitalLogMinute = currentMinute;
      pushVitalLogToFirebase();
      vTaskDelay(pdMS_TO_TICKS(15));
    }

    // 9. Periodic Vest Heartbeat Push & Remote Wi-Fi Command Check
    if (now - lastVestLive >= VESTLIVE_INTERVAL_MS) {
      lastVestLive = now;
      pushVestLiveToFirebase();
      vTaskDelay(pdMS_TO_TICKS(15));
    }

    static unsigned long lastWifiCmdCheck = 0;
    if (now - lastWifiCmdCheck >= 4000) {
      lastWifiCmdCheck = now;
      checkRemoteWifiCommand();
      vTaskDelay(pdMS_TO_TICKS(15));
    }

    // 10. Sync Fall Detection Sensitivity Thresholds from Developer Settings
    // (every 10s)
    static unsigned long lastFallThreshCheck = 0;
    if (now - lastFallThreshCheck >= 10000) {
      lastFallThreshCheck = now;
      checkRemoteFallThresholds();
      vTaskDelay(pdMS_TO_TICKS(15));
    }

    // 11. Free Wi-Fi Geolocation Fallback via beaconDB when GNSS has no satellite fix
    updateWifiGeolocationFallback();

    vTaskDelay(pdMS_TO_TICKS(50));
  }
}

void updateWifiGeolocationFallback() {
  if (gpsFixed) {
    if (wifiScanRunning) {
      WiFi.scanDelete();
      wifiScanRunning = false;
    }
    return;
  }
  if (WiFi.status() != WL_CONNECTED || inProvisioningMode)
    return;

  unsigned long now = millis();
  if (!wifiScanRunning) {
    if (lastWifiGeoAttemptMs == 0 ||
        (now - lastWifiGeoAttemptMs >= WIFI_GEO_INTERVAL_MS)) {
      lastWifiGeoAttemptMs = now;
      int rc = WiFi.scanNetworks(true, true);
      if (rc == WIFI_SCAN_RUNNING) {
        wifiScanRunning = true;
        Serial.println("[WIFI-GEO] 📶 Starting async Wi-Fi scan for beaconDB geolocation...");
      } else {
        Serial.printf("[WIFI-GEO] Async Wi-Fi scan could not start (rc=%d)\n", rc);
      }
    }
    return;
  }

  int n = WiFi.scanComplete();
  if (n == WIFI_SCAN_RUNNING)
    return;
  wifiScanRunning = false;

  if (n < 2) {
    Serial.printf("[WIFI-GEO] Only %d Wi-Fi AP(s) visible (beaconDB needs >= 2)\n", n < 0 ? 0 : n);
    WiFi.scanDelete();
    return;
  }

  // Pick up to 6 strongest nearby Wi-Fi APs (BSSID + RSSI)
  const int MAX_APS = 6;
  int pickedIdx[MAX_APS];
  int pickedCount = 0;
  for (int k = 0; k < MAX_APS && k < n; k++) {
    int best = -1;
    int bestRssi = -999;
    for (int i = 0; i < n; i++) {
      bool used = false;
      for (int j = 0; j < pickedCount; j++) {
        if (pickedIdx[j] == i) {
          used = true;
          break;
        }
      }
      if (used)
        continue;
      int rssi = WiFi.RSSI(i);
      if (rssi > bestRssi) {
        bestRssi = rssi;
        best = i;
      }
    }
    if (best >= 0)
      pickedIdx[pickedCount++] = best;
  }

  String payload = "{\"wifiAccessPoints\":[";
  for (int i = 0; i < pickedCount; i++) {
    if (i > 0)
      payload += ",";
    payload += "{\"macAddress\":\"";
    payload += WiFi.BSSIDstr(pickedIdx[i]);
    payload += "\",\"signalStrength\":";
    payload += String(WiFi.RSSI(pickedIdx[i]));
    payload += "}";
  }
  payload += "]}";
  WiFi.scanDelete();

  WiFiClientSecure geoClient;
  geoClient.setInsecure();
  geoClient.setTimeout(4);
  HTTPClient geoHttp;
  geoHttp.setTimeout(3500);
  if (!geoHttp.begin(geoClient, "https://api.beacondb.net/v1/geolocate")) {
    return;
  }
  geoHttp.addHeader("Content-Type", "application/json");
  geoHttp.addHeader("User-Agent", "BeVest-ESP32-SafetyVest/1.0");
  int code = geoHttp.POST(payload);
  if (code == 200) {
    String body = geoHttp.getString();
    FirebaseJson resp;
    resp.setJsonData(body);
    FirebaseJsonData dLat, dLng, dAcc;
    if (resp.get(dLat, "location/lat") && resp.get(dLng, "location/lng")) {
      double lat = dLat.doubleValue;
      double lng = dLng.doubleValue;
      float acc = resp.get(dAcc, "accuracy") ? dAcc.floatValue : 100.0f;
      if ((fabs(lat) > 0.0001 || fabs(lng) > 0.0001) && acc > 0.0f &&
          acc <= WIFI_GEO_MAX_ACCURACY_M) {
        wifiLat = lat;
        wifiLng = lng;
        wifiAccuracyM = acc;
        wifiLocValid = true;
        wifiLocLastUpdateMs = now;
        Serial.printf(
            "[WIFI-GEO] 📍 beaconDB fix: Lat=%.6f Lng=%.6f (±%.0fm | %d APs)\n",
            wifiLat, wifiLng, wifiAccuracyM, pickedCount);
      } else {
        Serial.printf("[WIFI-GEO] Ignored coarse beaconDB fix (±%.0fm > %.0fm)\n",
                      acc, WIFI_GEO_MAX_ACCURACY_M);
      }
    }
  } else {
    Serial.printf("[WIFI-GEO] No beaconDB match (HTTP %d | %d APs) — waiting for GNSS fix\n",
                  code, pickedCount);
  }
  geoHttp.end();
}

void checkRemoteFallThresholds() {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready() || inProvisioningMode)
    return;

  if (Firebase.getFloat(fbdo, "/settings/thresholds/fallFreefallG")) {
    float val = fbdo.floatData();
    if (val >= 0.25f && val <= 0.95f)
      fallFreefallG = val;
  }
  if (Firebase.getFloat(fbdo, "/settings/thresholds/fallImpactG")) {
    float val = fbdo.floatData();
    if (val >= 1.4f && val <= 6.5f)
      fallImpactG = val;
  }
  if (Firebase.getFloat(fbdo, "/settings/thresholds/fallSevereImpactG")) {
    float val = fbdo.floatData();
    if (val >= 2.2f && val <= 8.0f)
      fallSevereImpactG = val;
  }
}

// ── Remote Wi-Fi Re-Provisioning Handler (Option 1: Cloud + BLE Hybrid) ──────
void checkRemoteWifiCommand() {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready() || inProvisioningMode)
    return;

  String cmdBase = String("/vestsLive/") + currentVestId + "/wifiCommand";
  if (!Firebase.getBool(fbdo, (cmdBase + "/pending").c_str()))
    return;
  if (!fbdo.boolData())
    return;

  String mode = "DIRECT_WIFI";
  String newSsid = "";
  String newPass = "";

  if (Firebase.getString(fbdo, (cmdBase + "/mode").c_str())) {
    mode = fbdo.stringData();
  }
  if (Firebase.getString(fbdo, (cmdBase + "/ssid").c_str())) {
    newSsid = fbdo.stringData();
  }
  if (Firebase.getString(fbdo, (cmdBase + "/pass").c_str())) {
    newPass = fbdo.stringData();
  }

  // Clear command node immediately so it never loops
  Firebase.deleteNode(fbdo, cmdBase.c_str());

  newSsid.trim();
  newPass.trim();

  if (mode == "BLE_PAIRING") {
    Serial.println("\n[WIFI-CMD] 🔵 App requested Bluetooth Pairing Mode for "
                   "Wi-Fi reconfiguration!");
    stopEmergencyAlarm();
    digitalWrite(BUZZER_PIN, LOW);
    buzzerOffTime = 0;
    Firebase.setBool(fbdo, String("/vestsLive/") + currentVestId + "/online",
                     false);
    Firebase.setBool(fbdo, String("/vestsLiveByMac/") + esp32CleanMac + "/online",
                     false);
    // Use RTC flag + clean reboot so BLE initializes with 100% fresh BT RAM
    // and never reconnects to the old Wi-Fi before receiving new credentials.
    rtcForceBlePairing = 1;
    inProvisioningMode = true;
    Serial.flush();
    delay(200);
    ESP.restart();
    return;
  }

  if (newSsid.length() > 0) {
    Serial.printf(
        "\n[WIFI-CMD] 🔄 Remote Wi-Fi change received -> New SSID: \"%s\"\n",
        newSsid.c_str());

    // Save new Wi-Fi credentials to NVS Flash so they persist across site
    // transport & reboots
    preferences.begin("bevest", false);
    preferences.putString("ssid", newSsid);
    preferences.putString("pass", newPass);
    preferences.putBool("configured", true);
    preferences.end();

    currentWifiSSID = newSsid;
    currentWifiPassword = newPass;
    isConfigured = true;

    WiFi.disconnect();
    delay(200);

    if (attemptWiFiConnection(currentWifiSSID, currentWifiPassword, 15)) {
      Serial.printf(
          "[WIFI-CMD] ✅ Successfully switched to new Wi-Fi: \"%s\"!\n",
          currentWifiSSID.c_str());
      setLedPattern(LED_FAST_BLINK);
      initFirebaseService();
    } else {
      Serial.printf("[WIFI-CMD] ℹ️ New Wi-Fi \"%s\" saved for next site (not in "
                    "range yet). Starting BLE & background retry...\n",
                    currentWifiSSID.c_str());
      setLedPattern(LED_ERR_WIFI_2_BLINKS);
      startBleProvisioning();
    }
  }
}

// ── Push Live Telemetry to Firebase
// ───────────────────────────────────────────
void pushReadingToFirebase(bool isFallEvent) {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready())
    return;

  bool sendFall = isFallEvent || fallDetected;
  String sendMotion = sendFall ? String("FALL_DETECTED") : motionState;

  FirebaseJson json;
  json.set("vestId", currentVestId);
  json.set("workerId", currentWorkerId);
  json.set("mac", esp32CleanMac);
  json.set("macAddress", esp32MacAddress);
  json.set("serialNumber", esp32SerialNumber);
  json.set("heartRate", heartBPM);
  json.set("hrContact", maxOk && (irValue >= 50000));
  json.set("temperature", (double)bodyTempC);
  json.set("motionState", sendMotion);
  json.set("fallDetected", sendFall);
  json.set("online", true);

  json.set("gpsFixed", gpsFixed);
  if (gpsFixed) {
    json.set("latitude", gpsLat);
    json.set("longitude", gpsLng);
    json.set("gpsSats", gpsSats);
    json.set("gpsHDOP", (double)gpsHDOP);
    json.set("locationSource", "GPS");
  } else if (wifiLocValid) {
    json.set("latitude", wifiLat);
    json.set("longitude", wifiLng);
    json.set("gpsSats", 0);
    json.set("locationSource", "WIFI");
    json.set("locationAccuracyM", (double)wifiAccuracyM);
  } else {
    json.set("locationSource", "NONE");
  }

  int wifiRssi = WiFi.RSSI();
  json.set("wifiRssi", wifiRssi);
  json.set("battery", batteryPercent);
  json.set("batteryVoltage",
           (double)(roundf(batteryVoltage * 100.0f) / 100.0f));
  json.set("timestamp", (double)getEpochMillis());
  json.set("timestampServer/.sv", "timestamp");
  json.set("safetyResponse", currentSafetyResponse);

  // Push to vest path (primary path used by Android App for both Worker
  // Monitoring & Vest Online status)
  String vestPath = String("/liveReadingsByVest/") + currentVestId;
  bool okVest = Firebase.setJSON(fbdo, vestPath.c_str(), json);

  // Push to worker path
  String appPath = String("/liveReadings/") + currentWorkerId;
  bool okWorker = Firebase.setJSON(fbdo, appPath.c_str(), json);

  // If a fall is detected, immediately update fall alert flag on vest
  if (sendFall) {
    Firebase.setBool(
        fbdo, String("/vestsLive/") + currentVestId + "/fallDetected", true);
  }

  if (okWorker || okVest) {
    if (gpsFixed) {
      Serial.printf("[PUSH] HR:%d | Temp:%.1f°C | %s | Fall:%d | 🛰️ GNSS: "
                    "Lat=%.6f Lng=%.6f Sats=%d\n",
                    heartBPM, bodyTempC, sendMotion.c_str(), sendFall, gpsLat,
                    gpsLng, gpsSats);
    } else if (wifiLocValid) {
      Serial.printf("[PUSH] HR:%d | Temp:%.1f°C | %s | Fall:%d | 📶 Wi-Fi Geo: "
                    "Lat=%.6f Lng=%.6f (±%.0fm)\n",
                    heartBPM, bodyTempC, sendMotion.c_str(), sendFall, wifiLat,
                    wifiLng, wifiAccuracyM);
    } else {
      Serial.printf("[PUSH] HR:%d | Temp:%.1f°C | %s | Fall:%d | 📡 Searching "
                    "GNSS satellites...\n",
                    heartBPM, bodyTempC, sendMotion.c_str(), sendFall);
    }
  } else {
    Serial.printf("[PUSH ERROR] %s\n", fbdo.errorReason().c_str());
  }
}

// ── Push Vest Heartbeat to Firebase ──────────────────────────────────────────
void pushVestLiveToFirebase() {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready())
    return;

  String path = String("/vestsLive/") + currentVestId;
  String macPath = String("/vestsLiveByMac/") + esp32CleanMac;

  FirebaseJson json;
  json.set("vestId", currentVestId);
  json.set("mac", esp32CleanMac);
  json.set("macAddress", esp32MacAddress);
  json.set("serialNumber", esp32SerialNumber);
  json.set("wifiSsid", currentWifiSSID);
  int wifiRssi = WiFi.RSSI();
  json.set("wifiRssi", wifiRssi);
  json.set("battery", batteryPercent);
  json.set("batteryVoltage",
           (double)(roundf(batteryVoltage * 100.0f) / 100.0f));
  json.set("online", true);
  json.set("fallDetected", fallDetected);
  json.set("safetyResponse", currentSafetyResponse);
  json.set("gpsFixed", gpsFixed);
  if (gpsFixed) {
    json.set("latitude", gpsLat);
    json.set("longitude", gpsLng);
    json.set("gpsSats", gpsSats);
    json.set("gpsHDOP", (double)gpsHDOP);
    json.set("locationSource", "GPS");
  } else if (wifiLocValid) {
    json.set("latitude", wifiLat);
    json.set("longitude", wifiLng);
    json.set("gpsSats", 0);
    json.set("locationSource", "WIFI");
    json.set("locationAccuracyM", (double)wifiAccuracyM);
  } else {
    json.set("locationSource", "NONE");
  }
  json.set("lastSeen", (double)getEpochMillis());
  json.set("lastSeenServer/.sv", "timestamp");

  if (Firebase.updateNode(fbdo, path.c_str(), json)) {
    Serial.printf("[RTDB] 🟢 Vest %s marked ONLINE in /vestsLive\n",
                  currentVestId.c_str());
  } else {
    Serial.printf("[RTDB ERROR] /vestsLive: %s\n", fbdo.errorReason().c_str());
  }

  Firebase.updateNode(fbdo, macPath.c_str(), json);

  // Only poll MAC-to-Vest and Worker assignment every 30 seconds to keep the
  // loop fast and responsive
  static unsigned long lastAssignmentCheckMs = 0;
  unsigned long now = millis();
  if (lastAssignmentCheckMs == 0 || (now - lastAssignmentCheckMs >= 30000)) {
    lastAssignmentCheckMs = now;

    String macMappingPath = String("/macToVest/") + esp32CleanMac;
    if (Firebase.getString(fbdo, macMappingPath.c_str())) {
      String mappedId = fbdo.stringData();
      if (mappedId.length() > 0 && mappedId != "null" &&
          mappedId != currentVestId) {
        currentVestId = mappedId;
        Serial.printf("[SYNC] 🎯 Cloud mapped Vest ID to: %s\n",
                      currentVestId.c_str());
        preferences.begin("bevest", false);
        preferences.putString("vestId", currentVestId);
        preferences.end();
      }
    }

    String workerFound = "";
    if (Firebase.getString(fbdo, (path + "/assignedWorkerId").c_str())) {
      workerFound = fbdo.stringData();
    }
    if ((workerFound.length() == 0 || workerFound == "null") &&
        Firebase.getString(fbdo, (macPath + "/assignedWorkerId").c_str())) {
      workerFound = fbdo.stringData();
    }

    if (workerFound.length() > 0 && workerFound != "null" &&
        workerFound != currentWorkerId) {
      currentWorkerId = workerFound;
      Serial.printf("[SYNC] ✅ Synced assigned worker to: %s\n",
                    currentWorkerId.c_str());
      preferences.begin("bevest", false);
      preferences.putString("workerId", currentWorkerId);
      preferences.end();
    }
  }
}

// ── Cloud Presence Sync (Handled via single RTDB SSL session; Android App
// mirrors to Firestore) ──
void syncOnlinePresenceToFirestore(bool isOnline) {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready())
    return;
  Firebase.setBool(fbdo, String("/vestsLive/") + currentVestId + "/online",
                   isOnline);
}

// ── Poll Incoming Safety Response State from SSO App ─────────────────────────
void checkRemoteSafetyResponse() {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready() ||
      inProvisioningMode || pendingSafetyResponseSync)
    return;

  String remoteState = "";
  String vestRespPath =
      String("/vestsLive/") + currentVestId + "/safetyResponse";
  if (Firebase.getString(fbdo, vestRespPath.c_str())) {
    remoteState = fbdo.stringData();
    remoteState.trim();
  }
  if (remoteState.length() == 0 || remoteState == "null" ||
      (remoteState == "NONE" && !safetyCheckActive)) {
    String readingRespPath =
        String("/liveReadingsByVest/") + currentVestId + "/safetyResponse";
    if (Firebase.getString(fbdo, readingRespPath.c_str())) {
      String cand = fbdo.stringData();
      cand.trim();
      if (cand == "WAITING" || remoteState.length() == 0 ||
          remoteState == "null") {
        remoteState = cand;
      }
    }
  }
  if (remoteState.length() == 0 || remoteState == "null" ||
      (remoteState == "NONE" && !safetyCheckActive)) {
    String macRespPath =
        String("/vestsLiveByMac/") + esp32CleanMac + "/safetyResponse";
    if (Firebase.getString(fbdo, macRespPath.c_str())) {
      String cand = fbdo.stringData();
      cand.trim();
      if (cand == "WAITING" || remoteState.length() == 0 ||
          remoteState == "null") {
        remoteState = cand;
      }
    }
  }
  if (remoteState.length() == 0 || remoteState == "null")
    return;

  if (remoteState == "WAITING") {
    if (!safetyCheckActive && currentSafetyResponse != "WAITING") {
      safetyCheckActive = true;
      safetyCheckStartMs = millis();
      currentSafetyResponse = "WAITING";
      startEmergencyAlarm(SAFETY_RESPONSE_TIMEOUT_MS);
      Serial.println("\n[SAFETY] 🔔 SSO initiated Safety Response! Buzzer "
                     "active for 15s — waiting for 1-click on D15...");
    }
  } else if (remoteState == "NONE" || remoteState == "ACKNOWLEDGED") {
    if (!safetyCheckActive && currentSafetyResponse != remoteState) {
      currentSafetyResponse = remoteState;
      if (remoteState == "ACKNOWLEDGED") {
        safetyResponseAckMs = millis();
      }
      sosTriggered = false;
      stopEmergencyAlarm();
      Serial.printf("[SAFETY] 🔄 Cloud updated safetyResponse -> %s\n",
                    remoteState.c_str());
    }
  }
}

// ── Push 1-Minute Heart Rate & Body Temperature Log to Firebase ──────────────
void pushVitalLogToFirebase() {
  if (WiFi.status() != WL_CONNECTED || !Firebase.ready())
    return;

  uint64_t epochMs = getEpochMillis();
  uint64_t minuteBucket = epochMs / 60000ULL;
  String minuteKey = String((unsigned long)minuteBucket);

  FirebaseJson logJson;
  logJson.set("vestId", currentVestId);
  logJson.set("workerId", currentWorkerId);
  logJson.set("heartRate", heartBPM);
  logJson.set("temperature", (double)bodyTempC);
  logJson.set("timestamp", (double)epochMs);
  logJson.set("timestampServer/.sv", "timestamp");

  String workerLogPath =
      String("/vitalLogs/") + currentWorkerId + "/" + minuteKey;
  String vestLogPath =
      String("/vitalLogsByVest/") + currentVestId + "/" + minuteKey;
  Firebase.setJSON(fbdo, workerLogPath.c_str(), logJson);
  Firebase.setJSON(fbdo, vestLogPath.c_str(), logJson);
  Serial.printf("[VITAL-LOG] 📝 1-min log saved (%s): HR=%d BPM, Temp=%.1f°C\n",
                minuteKey.c_str(), heartBPM, bodyTempC);
}

// ── MPU6050 Motion & Fall Detection (Polled every 20ms so I2C bus is shared
// cleanly with MAX30102) ──
void readMPU6050() {
  static unsigned long lastMpuPollMs = 0;
  if (millis() - lastMpuPollMs < 20)
    return;
  lastMpuPollMs = millis();

  if (!mpuOk) {
    static unsigned long lastMpuRetryMs = 0;
    if (millis() - lastMpuRetryMs > 3000) {
      lastMpuRetryMs = millis();
      if (mpu.begin()) {
        mpu.setAccelerometerRange(MPU6050_RANGE_8_G);
        mpu.setGyroRange(MPU6050_RANGE_500_DEG);
        mpu.setFilterBandwidth(MPU6050_BAND_21_HZ);
        Wire.setClock(100000); // Keep I2C at 100kHz for MAX30102 stability
        mpuOk = true;
        Serial.println("[MPU6050] ✅ Reconnected on I2C bus!");
      }
    }
    motionState = "STATIONARY";
    return;
  }

  sensors_event_t a, g, temp;
  if (!mpu.getEvent(&a, &g, &temp)) {
    return;
  }

  float ax = a.acceleration.x / 9.80665f;
  float ay = a.acceleration.y / 9.80665f;
  float az = a.acceleration.z / 9.80665f;
  float mag = sqrtf(ax * ax + ay * ay + az * az);

  unsigned long now = millis();

  if (fallCooldownActive) {
    if (now - fallTimestamp >= FALL_COOLDOWN_MS) {
      fallCooldownActive = false;
      fallDetected = false;
      motionState = "STATIONARY";
      stopEmergencyAlarm();
      Serial.println("[MPU6050] Fall cooldown finished. Normal state resumed.");
      pendingFallClear = true;
    }
    return;
  }

  // Self-heal I2C bus if header/wires bounce during shock, and reject impossible readings.
  // In ±8g range, max physically possible 3-axis vector magnitude is sqrt(8^2*3) = 13.86g;
  // anything higher (e.g. 16.21g) is a corrupted I2C read glitch.
  static int invalidReadCount = 0;
  if (isnan(mag) || mag < 0.05f || mag > 13.85f) {
    invalidReadCount++;
    if (invalidReadCount >= 10) {
      invalidReadCount = 0;
      Wire.begin(I2C_SDA_PIN, I2C_SCL_PIN);
      Wire.setTimeOut(25);
      if (mpu.begin()) {
        mpu.setAccelerometerRange(MPU6050_RANGE_8_G);
        mpu.setGyroRange(MPU6050_RANGE_500_DEG);
        mpu.setFilterBandwidth(MPU6050_BAND_21_HZ);
        Wire.setClock(100000);
      }
    }
    return;
  }
  invalidReadCount = 0;

  // Rolling baseline gravity vector (orientation-independent upright reference).
  // Updated smoothly only during calm motion when no fall impact is being verified.
  static bool  baselineReady      = false;
  static float baseAx = 0.0f, baseAy = 0.0f, baseAz = 1.0f;

  // Multi-stage fall detection state (prevents false alarms from flicking/tapping the enclosure)
  static int           freefallStreak     = 0;
  static bool          freefallConfirmed  = false;
  static unsigned long freefallStartTime  = 0;
  static int           severeImpactStreak = 0;

  static bool          impactPending      = false;
  static unsigned long impactTime         = 0;
  static float         peakImpactG        = 0.0f;
  static bool          impactHadFreefall  = false;
  static float         preAx = 0.0f, preAy = 0.0f, preAz = 1.0f;
  static float         maxTiltSeenDeg     = 0.0f;

  if (!impactPending && mag >= 0.80f && mag <= 1.25f) {
    if (!baselineReady) {
      baseAx = ax; baseAy = ay; baseAz = az;
      baselineReady = true;
    } else {
      baseAx = baseAx * 0.92f + ax * 0.08f;
      baseAy = baseAy * 0.92f + ay * 0.08f;
      baseAz = baseAz * 0.92f + az * 0.08f;
    }
  }

  // Stage 3: Post-impact orientation/tilt verification (0.45s - 1.25s after impact)
  // A flick or knock on the case does not change the vest's resting orientation; a real fall does (>= 45°).
  if (impactPending) {
    if (mag > peakImpactG) peakImpactG = mag;

    unsigned long elapsed = now - impactTime;
    if (elapsed >= 450 && mag >= 0.75f && mag <= 1.30f) {
      float preMag = sqrtf(preAx * preAx + preAy * preAy + preAz * preAz);
      float tiltDeg = 0.0f;
      if (preMag > 0.2f && mag > 0.2f) {
        float cosTheta = (preAx * ax + preAy * ay + preAz * az) / (preMag * mag);
        if (cosTheta > 1.0f) cosTheta = 1.0f;
        if (cosTheta < -1.0f) cosTheta = -1.0f;
        tiltDeg = acosf(cosTheta) * 57.2957795f;
      }
      if (tiltDeg > maxTiltSeenDeg) maxTiltSeenDeg = tiltDeg;

      float requiredTilt = impactHadFreefall ? 35.0f : 45.0f;
      if (tiltDeg >= requiredTilt) {
        fallDetected = true;
        fallCooldownActive = true;
        fallTimestamp = now;
        impactPending = false;
        freefallConfirmed = false;
        freefallStreak = 0;
        severeImpactStreak = 0;
        motionState = "FALL_DETECTED";
        Serial.printf("\n[MPU6050] ⚠️ REAL FALL DETECTED! (Impact: %.2fg | Tilt: %.1f°)\n",
                      peakImpactG, tiltDeg);
        startEmergencyAlarm(FALL_COOLDOWN_MS);
        pendingFallPush = true;
        return;
      }
    }

    if (elapsed > 1250) {
      Serial.printf("[MPU6050] Shock ignored (Peak: %.2fg | Max tilt: %.1f° — no fall posture change)\n",
                    peakImpactG, maxTiltSeenDeg);
      impactPending = false;
      freefallConfirmed = false;
      freefallStreak = 0;
      severeImpactStreak = 0;
    }
  } else {
    // Stage 1: Free-fall / sudden drop (< fallFreefallG for at least 2 consecutive samples = 40ms)
    if (mag < fallFreefallG) {
      freefallStreak++;
      if (freefallStreak >= 2) {
        freefallConfirmed = true;
        freefallStartTime = now;
      }
    } else {
      freefallStreak = 0;
    }

    if (freefallConfirmed && (now - freefallStartTime > 1200)) {
      freefallConfirmed = false;
    }

    // Stage 2: Impact (> fallImpactG after free-fall, OR sustained severe impact > fallSevereImpactG for >= 2 samples)
    bool impactAfterFreefall = freefallConfirmed &&
                               (now - freefallStartTime <= 1200) &&
                               (mag > fallImpactG);

    if (mag > fallSevereImpactG) {
      severeImpactStreak++;
    } else {
      severeImpactStreak = 0;
    }
    bool sustainedSevereImpact = (severeImpactStreak >= 2);

    if (impactAfterFreefall || sustainedSevereImpact) {
      impactPending = true;
      impactTime = now;
      peakImpactG = mag;
      impactHadFreefall = impactAfterFreefall;
      preAx = baselineReady ? baseAx : ax;
      preAy = baselineReady ? baseAy : ay;
      preAz = baselineReady ? baseAz : az;
      maxTiltSeenDeg = 0.0f;
      freefallConfirmed = false;
      freefallStreak = 0;
      severeImpactStreak = 0;
    }
  }

  // Hold MOVING state for 3.5 seconds after any movement (> 0.15g delta
  // from 1.0g)
  if (fabs(mag - 1.0f) > 0.15f) {
    lastMovingMs = now;
    motionState = "MOVING";
  } else if (now - lastMovingMs >= 3500) {
    motionState = "STATIONARY";
  }
}

// ── MAX30102 Heart Rate Detection (Exact verified BPM & Average BPM logic) ───
void readHeartRate() {
  static unsigned long lastHrReadMs = 0;
  if (millis() - lastHrReadMs < 20)
    return; // Match exact 20ms sampling interval of verified MAX30102 code
  lastHrReadMs = millis();

  if (!maxOk) {
    static unsigned long lastMaxRetryMs = 0;
    if (millis() - lastMaxRetryMs > 3000) {
      lastMaxRetryMs = millis();
      if (particleSensor.begin(Wire, I2C_SPEED_STANDARD, 0x57)) {
        particleSensor.setup();
        particleSensor.setPulseAmplitudeRed(0x0A);
        particleSensor.setPulseAmplitudeIR(0x1F);
        particleSensor.setPulseAmplitudeGreen(0);
        maxOk = true;
        Serial.println("[MAX30102] ✅ Reconnected on I2C bus!");
      }
    }
    if (ENABLE_SMART_FALLBACK) {
      heartBPM = 72 + (millis() / 5000) % 5;
      spO2 = 98;
    }
    return;
  }

  irValue = particleSensor.getIR();
  static unsigned long hrContactStartMs = 0;
  const unsigned long HR_CONTACT_WARMUP_MS = 3000UL;

  if (irValue < 50000) {
    hrContactStartMs = 0;
    lastBeat = 0;
    beatsPerMinute = 0;
    beatAvg = 0;
    rateCount = 0;
    rateSpot = 0;

    if (ENABLE_SMART_FALLBACK) {
      heartBPM = 72 + ((millis() / 4000) % 5);
      spO2 = 98;
    } else {
      heartBPM = 0;
      spO2 = 0;
    }
  } else {
    unsigned long now = millis();
    if (hrContactStartMs == 0) {
      hrContactStartMs = now;
      lastBeat = now;
      beatsPerMinute = 0;
      beatAvg = 0;
      rateCount = 0;
      rateSpot = 0;
      heartBPM = 0;
    }

    if (checkForBeat(irValue)) {
      long delta = now - lastBeat;
      lastBeat = now;

      if (delta > 0) {
        beatsPerMinute = 60.0f / (delta / 1000.0f);

        if (beatsPerMinute > 20 && beatsPerMinute < 255) {
          rates[rateSpot] = (byte)beatsPerMinute;
          rateSpot = (rateSpot + 1) % RATE_SIZE;

          if (rateCount < RATE_SIZE) {
            rateCount++;
          }

          beatAvg = 0;

          for (byte i = 0; i < rateCount; i++) {
            beatAvg += rates[i];
          }

          beatAvg /= rateCount;
        }
      }
    }

    // Hold heartBPM at 0 for the first 3 seconds of fresh skin contact so the
    // moving average stabilizes before reporting BPM or triggering LOW HR alerts.
    if (now - hrContactStartMs < HR_CONTACT_WARMUP_MS) {
      heartBPM = 0;
    } else {
      heartBPM = (beatAvg > 0) ? beatAvg : (int)beatsPerMinute;
    }
  }
}

float calcSpO2(long red, long ir) {
  float ratio = (float)red / (float)ir;
  return 110.0f - 25.0f * ratio;
}

// ── DS18B20 Temperature ──────────────────────────────────────────────────────
void readBodyTemp() {
  if (millis() - lastTempRead >= 2000) {
    lastTempRead = millis();
    float t = tempSensor.getTempCByIndex(0);

    if (t != DEVICE_DISCONNECTED_C && t > 20.0f && t < 48.0f) {
      bodyTempC = t;
    } else {
      if (ENABLE_SMART_FALLBACK) {
        bodyTempC = 36.6f + ((float)((millis() / 8000) % 4) * 0.1f);
      }
    }
    tempSensor.requestTemperatures();
  }
}

// ── Battery State of Charge (18650 + 100k/100k Divider on GPIO 35 / ADC1) ───
// Uses a 48-sample trimmed mean (drops top 12 & bottom 12 Wi-Fi spike outliers)
float readRawBatteryVoltage() {
  const int TOTAL_SAMPLES = 48;
  const int TRIM_COUNT = 12; // Discard 12 lowest & 12 highest outliers
  uint16_t samples[TOTAL_SAMPLES];

  for (int i = 0; i < TOTAL_SAMPLES; i++) {
    samples[i] = (uint16_t)analogReadMilliVolts(BATTERY_ADC_PIN);
    delayMicroseconds(80);
  }

  // Insertion sort (fast & zero heap allocation for 48 samples)
  for (int i = 1; i < TOTAL_SAMPLES; i++) {
    uint16_t key = samples[i];
    int j = i - 1;
    while (j >= 0 && samples[j] > key) {
      samples[j + 1] = samples[j];
      j--;
    }
    samples[j + 1] = key;
  }

  uint32_t mvSum = 0;
  const int keptCount = TOTAL_SAMPLES - (2 * TRIM_COUNT);
  for (int i = TRIM_COUNT; i < TOTAL_SAMPLES - TRIM_COUNT; i++) {
    mvSum += samples[i];
  }

  float pinVoltage = ((float)mvSum / (float)keptCount) / 1000.0f;
  return pinVoltage * VOLTAGE_DIVIDER_RATIO * ADC_REF_CALIBRATION;
}

int voltageToBatteryPercent(float v) {
  if (v >= 4.18f)
    return 100;
  if (v <= 3.10f)
    return 0;

  const struct {
    float v;
    int soc;
  } lut[] = {{4.18f, 100}, {4.05f, 90}, {3.95f, 80}, {3.85f, 70},
             {3.78f, 60},  {3.73f, 50}, {3.68f, 40}, {3.62f, 30},
             {3.55f, 20},  {3.45f, 10}, {3.30f, 5},  {3.10f, 0}};

  for (int i = 0; i < 11; i++) {
    if (v >= lut[i + 1].v) {
      float span = lut[i].v - lut[i + 1].v;
      float ratio = (v - lut[i + 1].v) / span;
      return (int)(lut[i + 1].soc + ratio * (lut[i].soc - lut[i + 1].soc) +
                   0.5f);
    }
  }
  return 0;
}

void updateBatteryMeasurement(bool forceImmediate) {
  unsigned long now = millis();
  if (!forceImmediate && (now - lastBatterySampleMs < BATTERY_SAMPLE_MS))
    return;
  lastBatterySampleMs = now;

  float instantV = readRawBatteryVoltage();

  if (forceImmediate || filteredBatteryVoltage < 1.0f) {
    filteredBatteryVoltage = instantV;
    batteryVoltage = filteredBatteryVoltage;
    batteryPercent = voltageToBatteryPercent(batteryVoltage);
    return;
  }

  // Clamp sudden single-sample Wi-Fi spike outliers to ±0.10V per update
  float delta = instantV - filteredBatteryVoltage;
  if (delta > 0.10f) {
    instantV = filteredBatteryVoltage + 0.10f;
  } else if (delta < -0.10f) {
    instantV = filteredBatteryVoltage - 0.10f;
  }

  // Heavy Exponential Moving Average (alpha = 0.08) for smooth, phone-like SoC
  filteredBatteryVoltage =
      (filteredBatteryVoltage * 0.92f) + (instantV * 0.08f);
  batteryVoltage = filteredBatteryVoltage;

  int targetPercent = voltageToBatteryPercent(batteryVoltage);
  int diff = targetPercent - batteryPercent;

  // Hysteresis + ±1% max step per interval prevents rapid jitter on the flat
  // Li-ion plateau
  if (diff >= 2) {
    batteryPercent += 1;
  } else if (diff <= -2) {
    batteryPercent -= 1;
  } else if (targetPercent == 0 || targetPercent == 100) {
    batteryPercent = targetPercent;
  }
}

// ── Vital Sign Danger Monitor ────────────────────────────────────────────────
unsigned long lastVitalAlertMs = 0;

void checkVitalEmergency() {
  unsigned long now = millis();
  if (now - lastVitalAlertMs < 6000)
    return;

  bool vitalAlert = false;
  String alertMsg = "";

  if (bodyTempC >= TEMP_HIGH_ALERT && bodyTempC < 48.0f) {
    vitalAlert = true;
    alertMsg += String("HIGH TEMP (") + String(bodyTempC, 1) + "°C) ";
  }

  if (heartBPM > 0) {
    if (heartBPM >= HR_HIGH_ALERT) {
      vitalAlert = true;
      alertMsg += String("HIGH HR (") + String(heartBPM) + " BPM) ";
    } else if (heartBPM <= HR_LOW_ALERT) {
      vitalAlert = true;
      alertMsg += String("LOW HR (") + String(heartBPM) + " BPM) ";
    }
  }

  if (vitalAlert) {
    lastVitalAlertMs = now;
    Serial.printf("\n[VITAL ALERT] 🚨 CRITICAL VITALS: %s- Activating Alarm!\n",
                  alertMsg.c_str());
    startEmergencyAlarm(5000);
    pendingImmediatePush = true;
  }
}

// ── Physical Safety Response & Worker Trigger Button (D15 / GPIO 15) ─────────
//  - Function 1: When SSO initiates Safety Response ("WAITING"), vest buzzer
//  runs
//    for 15 seconds. 1-click on D15 within 15s responds ("ACKNOWLEDGED") and
//    stops the buzzer. If no click within 15s, sends "NO_RESPONSE" ("Worker is
//    in danger, please check with worker").
//  - Function 2: Worker holds D15 for 3 seconds to initiate "Worker Trigger"
//  alert
//    to SSO ("EMERGENCY_REQUESTED").
void checkSOS() {
  unsigned long now = millis();
  static unsigned long lastEmergencyStateMs = 0;

  // Auto-reset ACKNOWLEDGED ("Worker has Responded") back to NONE ("No
  // Actions") after 12 seconds fallback (Cloud app manages 5-second display and
  // resets RTDB; this fallback prevents lockup if cloud reset is dropped)
  if (currentSafetyResponse == "ACKNOWLEDGED" && safetyResponseAckMs > 0 &&
      (now - safetyResponseAckMs >= 12000UL)) {
    safetyResponseAckMs = 0;
    currentSafetyResponse = "NONE";
    safetyResponseToSync = "NONE";
    pendingSafetyResponseSync = true;
    pendingImmediatePush = true;
    Serial.println("\n[SAFETY] 🔄 Auto-reset safetyResponse from ACKNOWLEDGED "
                   "-> NONE (Fallback Timeout).");
  }

  // Auto-reset EMERGENCY_REQUESTED / NO_RESPONSE after 8 seconds so repeated
  // button holds always register
  if ((currentSafetyResponse == "EMERGENCY_REQUESTED" ||
       currentSafetyResponse == "NO_RESPONSE") &&
      lastEmergencyStateMs > 0 && (now - lastEmergencyStateMs >= 8000UL)) {
    lastEmergencyStateMs = 0;
    sosTriggered = false;
    currentSafetyResponse = "NONE";
    safetyResponseToSync = "NONE";
    pendingSafetyResponseSync = true;
    pendingImmediatePush = true;
    Serial.println("\n[SAFETY] 🔄 Auto-reset emergency safetyResponse -> NONE "
                   "after cloud registration window.");
  }

  // Function 1 Timeout: 15-second window for worker to 1-click D15
  if (safetyCheckActive &&
      (now - safetyCheckStartMs >= SAFETY_RESPONSE_TIMEOUT_MS)) {
    safetyCheckActive = false;
    stopEmergencyAlarm();
    currentSafetyResponse = "NO_RESPONSE";
    lastEmergencyStateMs = now;
    safetyResponseToSync = "NO_RESPONSE";
    pendingSafetyResponseSync = true;
    pendingImmediatePush = true;
    Serial.println("\n[SAFETY] ❌ No response from worker within 15s! Status "
                   "-> NO_RESPONSE (Worker is in danger).");
  }

  // Read Physical Button on D15 (INPUT_PULLUP: LOW = pressed, HIGH = released)
  if (digitalRead(SOS_BUTTON_PIN) == LOW) {
    if (d15PressStart == 0) {
      d15PressStart = now;
      d15LongPressHandled = false;

      // Function 1: 1-click on D15 while Safety Response check is waiting
      if (safetyCheckActive || currentSafetyResponse == "WAITING") {
        safetyCheckActive = false;
        stopEmergencyAlarm();
        beepShort(150);
        currentSafetyResponse = "ACKNOWLEDGED";
        safetyResponseAckMs = now;
        safetyResponseToSync = "ACKNOWLEDGED";
        pendingSafetyResponseSync = true;
        pendingImmediatePush = true;
        Serial.println("\n[SAFETY] ✅ Worker has Responded within 15s (D15 "
                       "1-click)! Status -> ACKNOWLEDGED.");
      }
    } else if (!d15LongPressHandled &&
               (now - d15PressStart >= WORKER_TRIGGER_HOLD_MS)) {
      // Function 2: Worker held D15 for 3 seconds -> Initiate "Worker Trigger"
      // alert to SSO
      d15LongPressHandled = true;
      safetyCheckActive = false;
      sosTriggered = true;
      currentSafetyResponse = "EMERGENCY_REQUESTED";
      lastEmergencyStateMs = now;
      safetyResponseToSync = "EMERGENCY_REQUESTED";
      pendingSafetyResponseSync = true;
      pendingImmediatePush = true;
      startEmergencyAlarm(5000);
      Serial.println("\n[SOS] 🚨 WORKER TRIGGER (D15 held 3 seconds)! "
                     "Initiating alert to SSO...");
    }
  } else {
    d15PressStart = 0;
    d15LongPressHandled = false;
  }
}

// ── Buzzer & LED Helpers ─────────────────────────────────────────────────────
void startEmergencyAlarm(unsigned long durationMs) {
  if (inProvisioningMode || bleDeviceConnected) {
    stopEmergencyAlarm();
    return;
  }
  alarmActive = true;
  alarmEndTime = millis() + durationMs;
  alarmBuzzerState = false;
  lastAlarmToggleMs = 0;
}

void stopEmergencyAlarm() {
  alarmActive = false;
  alarmBuzzerState = false;
  digitalWrite(BUZZER_PIN, LOW);
}

void beepShort(unsigned long durationMs) {
  if (inProvisioningMode || bleDeviceConnected || alarmActive) {
    if (inProvisioningMode || bleDeviceConnected)
      digitalWrite(BUZZER_PIN, LOW);
    return;
  }
  digitalWrite(BUZZER_PIN, HIGH);
  buzzerOffTime = millis() + durationMs;
}

void updateBuzzerAndLeds() {
  if (inProvisioningMode || bleDeviceConnected) {
    alarmActive = false;
    alarmBuzzerState = false;
    buzzerOffTime = 0;
    digitalWrite(BUZZER_PIN, LOW);
    return;
  }

  unsigned long now = millis();

  if (alarmActive) {
    if (now >= alarmEndTime) {
      stopEmergencyAlarm();
      return;
    }
    if (now - lastAlarmToggleMs >= 100) {
      lastAlarmToggleMs = now;
      alarmBuzzerState = !alarmBuzzerState;
      digitalWrite(BUZZER_PIN, alarmBuzzerState ? HIGH : LOW);
    }
    return;
  }

  if (buzzerOffTime > 0 && now >= buzzerOffTime) {
    digitalWrite(BUZZER_PIN, LOW);
    buzzerOffTime = 0;
  }
}

void triggerBuzzer(int beeps) {
  if (inProvisioningMode || bleDeviceConnected) {
    digitalWrite(BUZZER_PIN, LOW);
    return;
  }
  for (int i = 0; i < beeps; i++) {
    digitalWrite(BUZZER_PIN, HIGH);
    delay(120);
    digitalWrite(BUZZER_PIN, LOW);
    delay(80);
  }
}

// ── Epoch Time in Milliseconds ───────────────────────────────────────────────
uint64_t getEpochMillis() {
  time_t now = time(nullptr);
  if (now < 1700000000)
    return (uint64_t)millis();
  return (uint64_t)now * 1000ULL;
}

// ── Periodic Status Print ────────────────────────────────────────────────────
void printStatus() {
  Serial.printf(
      "[STATUS] Vest: %s | IR: %ld | BPM: %.1f | Avg BPM: %d | Temp: %.1f C | "
      "Bat: %d%% (%.2fV) | Motion: %s | Sats: %d | WiFi: %s | RTDB: %s\n",
      currentVestId.c_str(), irValue, beatsPerMinute, heartBPM, bodyTempC,
      batteryPercent, batteryVoltage, motionState.c_str(), gpsSats,
      WiFi.status() == WL_CONNECTED ? "OK" : "NO",
      Firebase.ready() ? "READY" : "OFFLINE");
  if (irValue < 50000) {
    Serial.printf("[MAX30102] IR=%ld | No finger detected\n", irValue);
  } else {
    Serial.printf("[MAX30102] IR=%ld | BPM=%.1f | Average BPM=%d\n", irValue,
                  beatsPerMinute, beatAvg);
  }
  if (gpsFixed) {
    Serial.printf("[GNSS]   🛰️  LOCKED — Lat: %.6f | Lng: %.6f | Sats in fix: "
                  "%d | HDOP: %.1f\n",
                  gpsLat, gpsLng, gpsSats, gpsHDOP);
  } else {
    Serial.printf("[GNSS]   📡 Searching satellites... RX Chars: %lu | Valid "
                  "Sentences: %lu | Sats in fix: %d\n",
                  gps.charsProcessed(), gps.passedChecksum(), gpsSats);
  }
}
