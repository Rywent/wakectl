#include <Arduino.h>
#include <WiFi.h>
#include <lwip/sockets.h>
#include <lwip/etharp.h>
#include <esp_netif_net_stack.h>
#include <fcntl.h>
#include <Preferences.h>
#include <cJSON.h>
#include <esp_crt_bundle.h>
#include <mqtt_client.h>
#include <time.h>
#include <atomic>
#include <memory>
#include <esp_random.h>
#include <esp_task_wdt.h>
#include <esp_wifi.h>
#include "WakeProtocol.h"
#include "WifiSetup.h"

struct Target {
  char id[wake::IdLength + 1]{};
  uint8_t mac[6]{};
  uint16_t pcPort = 0;
  IPAddress pcIp;
  bool enabled = false;
};

struct Settings {
  String ssid, wifiPassword, host, user, password, device;
  uint16_t port = 8883;
  Target legacy, targets[MaxTargets];
  uint8_t count = 0;
};

Settings settings;
String wakeTopic, ackTopic, statusTopic;
char session[33]{};
int subscription = -1;
bool sessionReady = false;
std::atomic<bool> mqttReady{false}, mqttFailed{false};
std::atomic<uint32_t> mqttLastAckAt{0};
std::atomic<unsigned> mqttPubAcks{0};
std::atomic<unsigned> wifiDisconnectReason{0};
bool configured = false, watchdog = false;
bool wifiSetupPaused = false;
uint32_t wifiSetupAt = 0;
constexpr uint32_t WifiSetupTimeout = 180000;
uint32_t wifiSavedAt = 0;
uint32_t ledSignalAt = 0;
unsigned ledFlashes = 0;
constexpr int BootPin = 9, BlueLedPin = 8;
constexpr uint32_t ReconnectMin = 500, ReconnectMax = 8000, ConnectLimit = 15000;
uint32_t mqttAttemptAt = 0, mqttOutageAt = 0, mqttRetryAt = 0;
uint32_t mqttBackoff = ReconnectMin, mqttRecoveryMs = 0, mqttOnlineAt = 0;
uint32_t wifiRetryAt = 0;
unsigned mqttAttempts = 0;
bool mqttOutage = false, mqttOnline = false;
esp_mqtt_client_handle_t mqtt = nullptr;

struct MqttWork {
  char id[wake::IdLength + 1];
  uint32_t generation;
  size_t probe;
  int64_t expiresAt;
  int8_t target;
  char targetId[wake::IdLength + 1];
};

QueueHandle_t mqttWork = nullptr;
std::atomic<uint32_t> mqttGeneration{0};
std::atomic<unsigned> subscriptions{0}, probes{0}, commands{0}, rejectedCommands{0}, queueDrops{0}, ackFailures{0};
unsigned udpAccepted = 0, udpErrors = 0;
int lastUdpError = 0;

bool parseTarget(const char *mac, const char *ip, const cJSON *port, Target &target);
bool sendWake(const Target &targetPc);
bool pcResponded(const Target &targetPc);

bool parseTarget(const char *mac, const char *ip, const cJSON *port, Target &target) {
  if (!mac || strlen(mac) != 17) return false;
  unsigned macSum = 0;
  for (int i = 0; i < 6; ++i) {
    const int pos = 3 * i;
    if ((i && mac[pos - 1] != ':') || !isxdigit(static_cast<unsigned char>(mac[pos])) ||
        !isxdigit(static_cast<unsigned char>(mac[pos + 1]))) return false;
    char byte[] = {mac[pos], mac[pos + 1], 0};
    target.mac[i] = strtoul(byte, nullptr, 16);
    macSum += target.mac[i];
  }
  if (!macSum || (target.mac[0] & 1)) return false;
  if (!ip || !*ip) {
    if (port && (!cJSON_IsNumber(port) || port->valuedouble != 0)) return false;
  } else {
    if (!target.pcIp.fromString(ip) || target.pcIp[0] == 0 || target.pcIp[0] >= 224 ||
        !cJSON_IsNumber(port) || port->valuedouble < 1 || port->valuedouble > 65535 ||
        port->valuedouble != port->valueint) return false;
    target.pcPort = port->valueint;
  }
  target.enabled = true;
  return true;
}

bool parseConfig(const char *json, Settings &result) {
  // cJSON represents strings as NUL-terminated UTF-8.
  if (strstr(json, "\\u0000")) return false;
  cJSON *root = cJSON_ParseWithOpts(json, nullptr, true);
  if (!cJSON_IsObject(root)) {
    cJSON_Delete(root);
    return false;
  }
  bool validFields = true;
  auto field = [root, &validFields](const char *name) -> String {
    const cJSON *item = cJSON_GetObjectItemCaseSensitive(root, name);
    if (item && !cJSON_IsString(item)) validFields = false;
    const char *value = cJSON_GetStringValue(item);
    return value ? String(value) : String();
  };
  result.ssid = field("ssid");
  result.wifiPassword = field("wifiPassword");
  result.host = field("host");
  result.user = field("user");
  result.password = field("password");
  result.device = field("device");
  String mac = field("mac");
  const String pcIp = field("pcIp");
  const cJSON *pcPort = cJSON_GetObjectItemCaseSensitive(root, "pcPort");
  const cJSON *targets = cJSON_GetObjectItemCaseSensitive(root, "targets");
  bool validPc = mac.isEmpty() ? targets && pcIp.isEmpty() &&
      (!pcPort || (cJSON_IsNumber(pcPort) && pcPort->valuedouble == 0)) :
      parseTarget(mac.c_str(), pcIp.c_str(), pcPort, result.legacy);
  if (targets) {
    validPc = validPc && cJSON_IsArray(targets) && cJSON_GetArraySize(targets) <= MaxTargets;
    const cJSON *row = nullptr;
    cJSON_ArrayForEach(row, targets) {
      if (!validPc) break;
      const char *id = cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(row, "id"));
      const cJSON *address = cJSON_GetObjectItemCaseSensitive(row, "pcIp");
      auto &target = result.targets[result.count];
      validPc = id && strlen(id) == wake::IdLength && wake::hexId(id) &&
          (!address || cJSON_IsString(address)) &&
          parseTarget(cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(row, "mac")),
              cJSON_GetStringValue(address), cJSON_GetObjectItemCaseSensitive(row, "pcPort"), target);
      for (uint8_t i = 0; validPc && i < result.count; ++i)
        validPc = strcmp(result.targets[i].id, id) != 0;
      if (validPc) {
        memcpy(target.id, id, wake::IdLength + 1);
        ++result.count;
      }
    }
  }
  const cJSON *port = cJSON_GetObjectItemCaseSensitive(root, "port");
  bool validPort = !port || (cJSON_IsNumber(port) && port->valuedouble >= 1 &&
      port->valuedouble <= 65535 && port->valuedouble == port->valueint);
  if (port && validPort) result.port = port->valueint;
  cJSON_Delete(root);
  const size_t wifiLength = result.wifiPassword.length();
  if (!validFields || !validPort || !validPc || (wifiLength && (wifiLength < 8 || wifiLength > 63))) return false;
  if (result.ssid.isEmpty() || result.ssid.length() > 32) return false;
  if (result.host.isEmpty()) return true;
  if (!wake::validHostname(result.host.c_str()) ||
      result.user.length() > 128 || result.password.length() > 256) return false;
  if (result.device.isEmpty() || result.device.length() > 48 || result.user.isEmpty()) return false;
  for (char c : result.device) {
    if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) && c != '_' && c != '-') return false;
  }
  return true;
}

bool sendWake(const Target &targetPc) {
  if (!targetPc.enabled || WiFi.status() != WL_CONNECTED) return false;
  uint8_t packet[102];
  memset(packet, 0xff, 6);
  for (int i = 0; i < 16; ++i) memcpy(packet + 6 + 6 * i, targetPc.mac, 6);
  int fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (fd < 0) {
    Serial.println("UDP socket failed");
    return false;
  }
  timeval timeout{0, 250000};
  setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
  sockaddr_in target{};
  target.sin_family = AF_INET;
  target.sin_port = htons(9);
  const uint32_t directed = static_cast<uint32_t>(WiFi.localIP()) | ~static_cast<uint32_t>(WiFi.subnetMask());
  // lwIP builds without IP_SOF_BROADCAST allow broadcasts by default.
#if IP_SOF_BROADCAST
  int enabled = 1;
  if (setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &enabled, sizeof(enabled)) != 0) {
    close(fd);
    return false;
  }
#endif
  bool sent = false;
  for (int attempt = 0; attempt < 3 && WiFi.status() == WL_CONNECTED; ++attempt) {
    if (attempt) delay(120);
    target.sin_addr.s_addr = attempt == 1 ? INADDR_BROADCAST : directed;
    if (sendto(fd, packet, sizeof(packet), 0, reinterpret_cast<sockaddr *>(&target), sizeof(target)) == sizeof(packet)) {
      ++udpAccepted;
      sent = true;
    } else {
      ++udpErrors;
      lastUdpError = errno;
    }
  }
  close(fd);
  if (!sent) Serial.println("UDP send failed");
  return sent;
}

// A TCP handshake needs a service on the PC. ARP alone can be answered in sleep.
bool pcResponded(const Target &targetPc) {
  if (!targetPc.enabled || !targetPc.pcPort || WiFi.status() != WL_CONNECTED) return false;
  const uint32_t ip = static_cast<uint32_t>(targetPc.pcIp);
  const uint32_t mask = static_cast<uint32_t>(WiFi.subnetMask());
  const uint32_t local = static_cast<uint32_t>(WiFi.localIP());
  if (!mask || ip == local || (ip & mask) != (local & mask) ||
      !(ip & ~mask) || (ip & ~mask) == ~mask) return false;

  const int fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
  if (fd < 0) return false;
  if (fcntl(fd, F_SETFL, O_NONBLOCK) < 0) {
    close(fd);
    return false;
  }
  sockaddr_in target{};
  target.sin_family = AF_INET;
  target.sin_port = htons(targetPc.pcPort);
  target.sin_addr.s_addr = ip;
  bool connected = connect(fd, reinterpret_cast<sockaddr *>(&target), sizeof(target)) == 0;
  if (!connected && errno == EINPROGRESS) {
    fd_set writable;
    FD_ZERO(&writable);
    FD_SET(fd, &writable);
    timeval timeout{0, 450000};
    int error = 0;
    socklen_t errorSize = sizeof(error);
    connected = select(fd + 1, nullptr, &writable, nullptr, &timeout) == 1 &&
        getsockopt(fd, SOL_SOCKET, SO_ERROR, &error, &errorSize) == 0 && error == 0;
  }
  close(fd);
  if (!connected) return false;

  ip4_addr_t address{ip};
  struct Lookup { ip4_addr_t address; const uint8_t *mac; } lookup{address, targetPc.mac};
  return esp_netif_tcpip_exec([](void *data) -> esp_err_t {
    auto &lookup = *static_cast<Lookup *>(data);
    auto *sta = esp_netif_get_handle_from_ifkey("WIFI_STA_DEF");
    if (!sta) return ESP_FAIL;
    auto *netif = static_cast<struct netif *>(esp_netif_get_netif_impl(sta));
    struct eth_addr *mac = nullptr;
    const ip4_addr_t *cachedIp = nullptr;
    return netif && etharp_find_addr(netif, &lookup.address, &mac, &cachedIp) >= 0 &&
        mac && memcmp(mac->addr, lookup.mac, 6) == 0 ? ESP_OK : ESP_FAIL;
  }, &lookup) == ESP_OK;
}

void publishPresence() {
  char payload[60];
  snprintf(payload, sizeof(payload), "online %s %lld", session, static_cast<long long>(time(nullptr)));
  if (esp_mqtt_client_enqueue(mqtt, statusTopic.c_str(), payload, 0, 1, 1, true) < 0) ++ackFailures;
}

void onMqtt(void *, esp_event_base_t, int32_t eventId, void *data) {
  auto *event = static_cast<esp_mqtt_event_handle_t>(data);
  switch (eventId) {
    case MQTT_EVENT_CONNECTED: {
      uint8_t random[16];
      esp_fill_random(random, sizeof(random));
      for (size_t i = 0; i < sizeof(random); ++i) snprintf(session + i * 2, 3, "%02x", random[i]);
      sessionReady = false;
      mqttLastAckAt = millis();
      ++mqttGeneration;
      subscription = esp_mqtt_client_subscribe(event->client, wakeTopic.c_str(), 1);
      if (subscription < 0) mqttFailed = true;
      return;
    }
    case MQTT_EVENT_SUBSCRIBED:
      if (subscription == event->msg_id) {
        if (!event->data || event->data_len != 1 || event->data[0] != 1) {
          Serial.println("MQTT QoS 1 subscription refused");
          mqttFailed = true;
          return;
        }
        sessionReady = true;
        ++subscriptions;
        mqttReady = true;
      }
      return;
    case MQTT_EVENT_PUBLISHED:
      mqttLastAckAt = millis();
      ++mqttPubAcks;
      return;
    case MQTT_EVENT_ERROR:
      if (event->error_handle) Serial.printf("MQTT error type=%d reason=%d tls=%d verify=%d socket=%d\n",
          event->error_handle->error_type, event->error_handle->connect_return_code,
          event->error_handle->esp_tls_last_esp_err, event->error_handle->esp_tls_cert_verify_flags,
          event->error_handle->esp_transport_sock_errno);
      [[fallthrough]];
    case MQTT_EVENT_DISCONNECTED:
      sessionReady = false;
      mqttReady = false;
      mqttFailed = true;
      return;
    case MQTT_EVENT_DATA:
      break;
    default:
      return;
  }
  if (!sessionReady || event->retain || event->qos != 1 || event->current_data_offset != 0 ||
      event->total_data_len != event->data_len || event->topic_len != static_cast<int>(wakeTopic.length()) ||
      memcmp(event->topic, wakeTopic.c_str(), event->topic_len) != 0) return;

  const char *body = event->data;
  size_t size = event->data_len;
  MqttWork work{};
  work.target = 0; // Legacy target.
  if (!wake::unwrapTarget(body, size, work.targetId)) return;
  if (work.targetId[0]) {
    work.target = -1;
    for (uint8_t i = 0; i < settings.count; ++i)
      if (strcmp(settings.targets[i].id, work.targetId) == 0) work.target = i + 1;
  }
  const size_t prefix = wake::probePrefix(body, size);
  if (prefix) {
    static uint32_t lastProbe[MaxTargets + 2]{};
    const uint32_t tick = millis();
    auto &last = lastProbe[work.target + 1];
    if (last && tick - last < 250) return;
    last = tick;
    ++probes;
  } else {
    if (!wake::validCommand(body, size, session, time(nullptr))) {
      ++rejectedCommands;
      return;
    }
    for (size_t i = 66; i < wake::CommandLength; ++i)
      work.expiresAt = work.expiresAt * 10 + body[i] - '0';
    work.expiresAt += wake::MaxAge;
    ++commands;
  }
  memcpy(work.id, body + prefix, wake::IdLength);
  work.generation = mqttGeneration;
  work.probe = prefix;
  if (xQueueSend(mqttWork, &work, 0) != pdTRUE) ++queueDrops;
}

// Network operations run on the Arduino loop so the MQTT task can keep receiving and sending ACKs.
void serviceMqttWork() {
  static wake::History history[MaxTargets + 1];
  static uint32_t lastSent[MaxTargets + 1]{};
  MqttWork work;
  while (xQueueReceive(mqttWork, &work, 0) == pdTRUE) {
    if (!mqttReady || work.generation != mqttGeneration ||
        (!work.probe && time(nullptr) > work.expiresAt)) continue;
    const Target *target = work.target < 0 ? nullptr :
        work.target == 0 ? &settings.legacy : &settings.targets[work.target - 1];
    char reply[144];
    char *payload = reply;
    if (work.targetId[0]) payload += snprintf(reply, sizeof(reply), "v3 %s ", work.targetId);
    const size_t remaining = sizeof(reply) - (payload - reply);
    if (!target) {
      snprintf(payload, remaining, "%s missing", work.id);
    } else if (work.probe) {
      const auto now = static_cast<long long>(time(nullptr));
      if (work.probe == 7) {
        const String address = pcResponded(*target) ? target->pcIp.toString() : String("unknown");
        snprintf(payload, remaining, "%s alive %s %lld %s", work.id, session, now, address.c_str());
      } else {
        snprintf(payload, remaining, "%s alive %s %lld", work.id, session, now);
      }
    } else {
      auto &sentAt = lastSent[work.target];
      auto &targetHistory = history[work.target];
      const char *code = targetHistory.find(work.id);
      if (!code && sentAt && millis() - sentAt < 1500) continue;
      if (!code) {
        code = sendWake(*target) ? "sent" : "failed";
        sentAt = millis();
        targetHistory.remember(work.id, code);
      }
      snprintf(payload, remaining, "%s %s", work.id, code);
    }
    if (!mqttReady || esp_mqtt_client_enqueue(mqtt, ackTopic.c_str(), reply, 0, 1, 0, true) < 0) ++ackFailures;
    break;
  }
}

void startMqtt() {
  wakeTopic = "wakectl/" + settings.device + "/wake";
  ackTopic = "wakectl/" + settings.device + "/ack";
  statusTopic = "wakectl/" + settings.device + "/status";
  esp_mqtt_client_config_t config{};
  config.broker.address.hostname = settings.host.c_str();
  config.broker.address.port = settings.port;
  config.broker.address.transport = MQTT_TRANSPORT_OVER_SSL;
  config.broker.verification.crt_bundle_attach = esp_crt_bundle_attach;
  config.credentials.username = settings.user.c_str();
  config.credentials.authentication.password = settings.password.isEmpty() ? nullptr : settings.password.c_str();
  config.session.protocol_ver = MQTT_PROTOCOL_V_3_1_1;
  config.session.keepalive = 30;
  config.session.last_will.topic = statusTopic.c_str();
  config.session.last_will.msg = "offline";
  config.session.last_will.qos = 1;
  config.session.last_will.retain = true;
  config.network.timeout_ms = 5000;
  config.network.disable_auto_reconnect = true;
  config.buffer.size = 512;
  config.outbox.limit = 4096;
  mqtt = esp_mqtt_client_init(&config);
  if (!mqtt) return;
  if (esp_mqtt_client_register_event(mqtt, MQTT_EVENT_ANY, onMqtt, nullptr) != ESP_OK ||
      esp_mqtt_client_start(mqtt) != ESP_OK) {
    esp_mqtt_client_destroy(mqtt);
    mqtt = nullptr;
  }
}

void stopMqtt() {
  if (mqtt) esp_mqtt_client_destroy(mqtt);
  mqtt = nullptr;
  mqttReady = false;
  mqttFailed = false;
  mqttOnline = false;
  if (mqttWork) xQueueReset(mqttWork);
}

void openMqttOutage() {
  if (mqttOutage) return;
  mqttOutage = true;
  mqttOutageAt = millis();
}

void scheduleMqttRetry() {
  const uint32_t delayMs = min(mqttBackoff + esp_random() % 250, ReconnectMax);
  mqttRetryAt = millis() + delayMs;
  mqttBackoff = min(mqttBackoff * 2, ReconnectMax);
  Serial.printf("MQTT retry in %lu ms\n", static_cast<unsigned long>(delayMs));
}

void serviceMqttConnection(bool wifi) {
  if (!configured || !mqttWork || settings.host.isEmpty() || wifiSetupPaused) return;
  const uint32_t now = millis();
  const bool ready = mqttReady;
  const uint32_t lastAckAt = mqttLastAckAt;
  const uint32_t ackSilence = millis() - lastAckAt;
  const bool connectExpired = !ready && now - mqttAttemptAt >= ConnectLimit;
  if (mqtt && (!wifi || mqttFailed || connectExpired)) {
    const char *reason = !wifi ? "wifi_lost" : mqttFailed ? "client_disconnected_or_error" :
        "connect_or_suback_timeout";
    openMqttOutage();
    Serial.printf("MQTT down reason=%s attempt_ms=%lu online_ms=%lu last_puback_ms=%lu\n",
        reason, static_cast<unsigned long>(now - mqttAttemptAt),
        static_cast<unsigned long>(mqttOnline ? now - mqttOnlineAt : 0),
        static_cast<unsigned long>(ackSilence));
    stopMqtt();
    if (wifi) scheduleMqttRetry();
  }
  if (!wifi || time(nullptr) <= 1700000000) return;
  if (!mqtt && static_cast<int32_t>(millis() - mqttRetryAt) >= 0) {
    openMqttOutage();
    mqttAttemptAt = millis();
    ++mqttAttempts;
    Serial.printf("MQTT connecting attempt=%u\n", mqttAttempts);
    startMqtt();
    if (!mqtt) {
      Serial.println("MQTT client initialization failed");
      scheduleMqttRetry();
    }
  }
  if (!mqtt || !mqttReady) return;
  if (!mqttOnline) {
    mqttOnline = true;
    mqttOnlineAt = millis();
    mqttRecoveryMs = mqttOnlineAt - mqttOutageAt;
    mqttOutage = false;
    mqttBackoff = ReconnectMin;
    Serial.printf("MQTT subscribed attempt_ms=%lu recovery_ms=%lu\n",
        static_cast<unsigned long>(mqttOnlineAt - mqttAttemptAt), static_cast<unsigned long>(mqttRecoveryMs));
    publishPresence();
  }
}

bool applyConfigPatch(const char *json, const char *saved, String &output) {
  if (strstr(json, "\\u0000")) return false;
  using Json = std::unique_ptr<cJSON, decltype(&cJSON_Delete)>;
  Json patch(cJSON_ParseWithOpts(json, nullptr, true), cJSON_Delete);
  Json config(cJSON_ParseWithOpts(saved, nullptr, true), cJSON_Delete);
  if (!cJSON_IsObject(config.get()) || !cJSON_IsObject(patch.get()) || !patch->child) return false;
  const char *allowed[] = {"ssid", "wifiPassword", "mac", "host", "port", "user", "password", "device", "pcIp", "pcPort"};
  const cJSON *item = nullptr;
  cJSON_ArrayForEach(item, patch.get()) {
    bool known = false;
    for (const char *name : allowed) known |= strcmp(name, item->string) == 0;
    if (!known || item != cJSON_GetObjectItemCaseSensitive(patch.get(), item->string)) return false;
    Json copy(cJSON_Duplicate(item, false), cJSON_Delete);
    if (!copy) return false;
    bool copied = cJSON_GetObjectItemCaseSensitive(config.get(), item->string)
        ? cJSON_ReplaceItemInObjectCaseSensitive(config.get(), item->string, copy.get())
        : cJSON_AddItemToObject(config.get(), item->string, copy.get());
    if (!copied) return false;
    copy.release();
  }
  std::unique_ptr<char, decltype(&cJSON_free)> merged(cJSON_PrintUnformatted(config.get()), cJSON_free);
  if (!merged || strlen(merged.get()) > 2041) return false;
  output = merged.get();
  return output.length() == strlen(merged.get());
}

String readConfig() {
  Preferences prefs;
  return prefs.begin("wakectl", true) ? prefs.getString("config", "") : String();
}

const char *storeConfig(const String &input, bool patch) {
  Preferences prefs;
  if (!prefs.begin("wakectl", false)) return "WRITE FAILED";
  String next = input;
  if (patch) {
    const String saved = prefs.getString("config", "");
    if (saved.isEmpty()) return "MISSING";
    if (!applyConfigPatch(input.c_str(), saved.c_str(), next)) return "INVALID";
  }
  Settings updated;
  if (!parseConfig(next.c_str(), updated)) return "INVALID";
  if (prefs.putString("config", next) != next.length()) return "WRITE FAILED";
  return "OK";
}

void signalSetupLed(unsigned flashes) {
  ledSignalAt = millis();
  ledFlashes = flashes;
}

bool beginWifiSetup() {
  if (wifiSetupOpen()) return true;
  if (mqtt) {
    stopMqtt();
  }
  wifiSetupPaused = true;
  WiFi.disconnect(true, false, 500);
  if (!openWifiSetup()) {
    closeWifiSetup();
    return false;
  }
  wifiSetupAt = millis();
  signalSetupLed(1);
  return true;
}

void handleWifiSetup() {
  if (wifiSetupSaved()) {
    if (!wifiSavedAt) {
      wifiSavedAt = millis();
      signalSetupLed(1);
    }
    if (millis() - wifiSavedAt >= 1500) {
      closeWifiSetup();
      ESP.restart();
    }
  } else if (wifiSetupOpen() && millis() - wifiSetupAt >= WifiSetupTimeout) {
    closeWifiSetup();
  }
}

void saveUsbConfig(const String &line, bool patch) {
  if (wifiSetupOpen() || wifiSetupSaved()) {
    Serial.println("CONFIG BUSY");
    return;
  }
  const char *result = storeConfig(line.substring(patch ? 6 : 7), patch);
  Serial.printf("CONFIG %s\n", result);
  if (strcmp(result, "OK") != 0) return;
  Serial.flush();
  delay(250);
  ESP.restart();
}

void handleUsb(const String &line) {
  if (line == "PING") {
    Serial.println("WAKECTL READY");
  } else if (line == "AP CLOSE") {
    if (wifiSetupOpen() && !wifiSetupSaved()) closeWifiSetup();
    Serial.println("AP CLOSED");
  } else if (line == "PAIR INFO") {
    const String code = wifiPairingCode();
    if (code.length() == 64) Serial.printf("PAIR INFO %s\n", code.c_str());
    else Serial.println("PAIR UNAVAILABLE");
  } else if (line == "AP INFO") {
    const String name = setupSsid();
    const String password = setupPassword();
    if (name.length() && password.length()) Serial.printf("AP INFO %s %s\n", name.c_str(), password.c_str());
    else Serial.println("AP UNAVAILABLE");
  } else if (line == "AP START") {
    Serial.println(beginWifiSetup() ? "AP STARTED" : "AP UNAVAILABLE");
  } else if (line == "NETWORK") {
    Serial.println(WiFi.status() == WL_CONNECTED ? "NETWORK READY" : "NETWORK WAIT");
  } else if (line == "DIAG") {
    const unsigned reason = wifiDisconnectReason.load();
    const char *reasonName = reason ? WiFi.STA.disconnectReasonName(static_cast<wifi_err_reason_t>(reason)) : "NONE";
    Serial.printf("DIAG config=%s wifi=%d wifi_reason=%u(%s) clock=%s mqtt=%s heap=%lu min_heap=%lu reset=%d ap=%s\n",
        configured ? "ok" : "missing", WiFi.status(),
        reason, reasonName,
        time(nullptr) > 1700000000 ? "ok" : "waiting", mqttReady ? "ready" : "idle",
        static_cast<unsigned long>(ESP.getFreeHeap()), static_cast<unsigned long>(ESP.getMinFreeHeap()),
        esp_reset_reason(), wifiSetupOpen() ? "on" : "off");
    Serial.printf("COUNTERS epoch=%lld rssi=%d subscriptions=%u probes=%u wake=%u rejected=%u queue_full=%u ack_errors=%u udp=%u udp_errors=%u udp_errno=%d\n",
        static_cast<long long>(time(nullptr)), WiFi.RSSI(), subscriptions.load(), probes.load(), commands.load(),
        rejectedCommands.load(), queueDrops.load(), ackFailures.load(), udpAccepted, udpErrors, lastUdpError);
    Serial.printf("MQTT_DIAG attempts=%u pubacks=%u recovery_ms=%lu\n",
        mqttAttempts, mqttPubAcks.load(), static_cast<unsigned long>(mqttRecoveryMs));
  } else if (line == "WAKE") {
    Serial.println(sendWake(settings.legacy) ? "WAKE SENT" : "WAKE FAILED");
  } else if (line.startsWith("CONFIG ") || line.startsWith("PATCH ")) {
    saveUsbConfig(line, line.startsWith("PATCH "));
  }
}

void handleBootButton() {
  static uint32_t pressedAt = 0;
  static bool wasPressed = false, consumed = false;
  const uint32_t now = millis();
  const bool pressed = digitalRead(BootPin) == LOW;
  if (pressed && !wasPressed) pressedAt = now;
  if (!pressed) consumed = false;
  wasPressed = pressed;
  if (pressed && !consumed && now - pressedAt >= 2000) {
    consumed = true;
    if (!wifiSetupOpen() && !wifiSavedAt && !beginWifiSetup()) signalSetupLed(3);
  }
  bool light = wifiSetupOpen() && !wifiSavedAt;
  if (ledFlashes) {
    constexpr unsigned phaseMs = 180;
    const unsigned phase = (millis() - ledSignalAt) / phaseMs;
    if (phase > ledFlashes * 2) ledFlashes = 0;
    else light = phase % 2 == 1;
  }
  digitalWrite(BlueLedPin, light ? LOW : HIGH);
}

void startWifi() {
  WiFi.mode(WIFI_STA);
  // Apply the radio settings verified on this board before the first association.
  const bool sleepDisabled = WiFi.setSleep(false);
  const esp_err_t protocol = esp_wifi_set_protocol(WIFI_IF_STA, WIFI_PROTOCOL_11B | WIFI_PROTOCOL_11G);
  const esp_err_t bandwidth = esp_wifi_set_bandwidth(WIFI_IF_STA, WIFI_BW_HT20);
  const bool lowPower = WiFi.setTxPower(WIFI_POWER_8_5dBm);
  if (!sleepDisabled || protocol != ESP_OK || bandwidth != ESP_OK || !lowPower) {
    Serial.println("Wi-Fi compatibility settings could not all be applied");
  }
  WiFi.setAutoReconnect(true);
  wifiRetryAt = millis() + 15000;
  WiFi.begin(settings.ssid.c_str(), settings.wifiPassword.c_str());
}

void setup() {
  Serial.begin(115200);
  pinMode(BootPin, INPUT_PULLUP);
  pinMode(BlueLedPin, OUTPUT);
  digitalWrite(BlueLedPin, HIGH);
  esp_task_wdt_config_t wdt{
    .timeout_ms = 20000,
    .idle_core_mask = 0,
    .trigger_panic = true,
  };
#ifdef CONFIG_ESP_TASK_WDT_CHECK_IDLE_TASK_CPU0
  wdt.idle_core_mask |= 1U;
#endif
#ifdef CONFIG_ESP_TASK_WDT_CHECK_IDLE_TASK_CPU1
  wdt.idle_core_mask |= 2U;
#endif
  esp_err_t initialized = esp_task_wdt_init(&wdt);
  if (initialized == ESP_ERR_INVALID_STATE) initialized = esp_task_wdt_reconfigure(&wdt);
  if (initialized == ESP_OK) watchdog = esp_task_wdt_add(nullptr) == ESP_OK;
  if (!watchdog) Serial.println("Loop watchdog unavailable");
  WiFi.persistent(false);
  mqttWork = xQueueCreate(8, sizeof(MqttWork));
  const String config = readConfig();
  configured = parseConfig(config.c_str(), settings);
  if (!configured) Serial.println("No valid configuration");
  WiFi.onEvent([](arduino_event_id_t, arduino_event_info_t info) {
    const unsigned reason = info.wifi_sta_disconnected.reason;
    wifiDisconnectReason = reason ? reason : WIFI_REASON_UNSPECIFIED;
  }, ARDUINO_EVENT_WIFI_STA_DISCONNECTED);
  if (configured) startWifi();
}

void loop() {
  handleWifiSetup();
  handleBootButton();
  if (wifiSetupPaused && !wifiSetupOpen() && !wifiSetupSaved()) {
    wifiSetupPaused = false;
    if (configured) startWifi();
  }
  static String line;
  static bool overflow;
  for (int i = 0; i < 256 && Serial.available(); ++i) {
    char c = Serial.read();
    if (c == '\n') {
      if (!overflow) handleUsb(line);
      else Serial.println("CONFIG TOO LONG");
      line = "";
      overflow = false;
    } else if (c == '\0') {
      overflow = true;
    } else if (c != '\r' && !overflow) {
      if (line.length() < 2048) line += c;
      else overflow = true;
    }
  }
  static bool hadWifi = false;
  const bool wifi = WiFi.STA.connected() && WiFi.STA.hasIP();
  if (wifi && !hadWifi) {
    Serial.println("Wi-Fi connected");
    if (!settings.host.isEmpty()) configTime(0, 0, "time.cloudflare.com", "pool.ntp.org");
    mqttBackoff = ReconnectMin;
    mqttRetryAt = millis();
  }
  if (!wifi && hadWifi) {
    const unsigned reason = wifiDisconnectReason.load();
    Serial.printf("Wi-Fi disconnected, last reason=%u\n", reason);
    wifiRetryAt = millis() + 15000;
  }
  hadWifi = wifi;

  if (!wifi && configured && !wifiSetupPaused &&
      static_cast<int32_t>(millis() - wifiRetryAt) >= 0) {
    wifiRetryAt = millis() + 15000;
    Serial.printf("Wi-Fi reconnect requested result=%s\n", WiFi.reconnect() ? "started" : "busy");
  }
  serviceMqttConnection(wifi);
  if (mqttWork) serviceMqttWork();
  if (watchdog) esp_task_wdt_reset();
  delay(10);
}
