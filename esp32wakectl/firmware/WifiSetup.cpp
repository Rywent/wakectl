#include "WifiSetup.h"

#include <Preferences.h>
#include <WiFi.h>
#include <atomic>
#include <cJSON.h>
#include <esp_http_server.h>
#include <esp_random.h>
#include <mbedtls/gcm.h>
#include <mbedtls/md.h>
#include <memory>
#include <new>

namespace {
constexpr size_t KeySize = 32, NonceSize = 12, TagSize = 16, MaxBody = 2304;
const IPAddress ApAddress(192, 168, 4, 1);
httpd_handle_t server = nullptr;
String ssid, password;
uint8_t requestKey[KeySize], responseKey[KeySize], challenge[16];
std::atomic<bool> saved{false};
using Json = std::unique_ptr<cJSON, decltype(&cJSON_Delete)>;

String hex(const uint8_t *bytes, size_t size) {
  String result;
  result.reserve(size * 2);
  constexpr char digits[] = "0123456789abcdef";
  for (size_t i = 0; i < size; ++i) {
    result += digits[bytes[i] >> 4];
    result += digits[bytes[i] & 15];
  }
  return result;
}

bool pairingKey(uint8_t (&key)[KeySize]) {
  Preferences prefs;
  if (!prefs.begin("wakectl", false)) return false;
  const size_t size = prefs.getBytesLength("pair_v1");
  if (size) return size == KeySize && prefs.getBytes("pair_v1", key, KeySize) == KeySize;
  // The caller has enabled Wi-Fi, providing a hardware entropy source.
  esp_fill_random(key, KeySize);
  return prefs.putBytes("pair_v1", key, KeySize) == KeySize;
}

bool derive(const uint8_t *key, char purpose, const uint8_t (&session)[8], uint8_t *out) {
  uint8_t input[9];
  input[0] = purpose;
  memcpy(input + 1, session, sizeof(session));
  return mbedtls_md_hmac(mbedtls_md_info_from_type(MBEDTLS_MD_SHA256),
                       key, KeySize, input, sizeof(input), out) == 0;
}

bool decrypt(uint8_t *body, size_t size, uint8_t *plain) {
  const size_t length = size - NonceSize - TagSize;
  mbedtls_gcm_context gcm;
  mbedtls_gcm_init(&gcm);
  const bool valid = mbedtls_gcm_setkey(&gcm, MBEDTLS_CIPHER_ID_AES, requestKey, 256) == 0 &&
      mbedtls_gcm_auth_decrypt(&gcm, length, body, NonceSize, nullptr, 0,
          body + NonceSize + length, TagSize, body + NonceSize, plain) == 0;
  mbedtls_gcm_free(&gcm);
  return valid && !memchr(plain, '\0', length);
}

esp_err_t respond(httpd_req_t *request, const uint8_t *requestNonce, const String &plain) {
  if (!plain.length() || plain.length() > MaxBody)
    return httpd_resp_send_err(request, HTTPD_500_INTERNAL_SERVER_ERROR, "Response unavailable");
  const size_t size = NonceSize + plain.length() + TagSize;
  std::unique_ptr<uint8_t[]> body(new (std::nothrow) uint8_t[size]);
  if (!body) return ESP_FAIL;
  esp_fill_random(body.get(), NonceSize);
  mbedtls_gcm_context gcm;
  mbedtls_gcm_init(&gcm);
  const bool encrypted = mbedtls_gcm_setkey(&gcm, MBEDTLS_CIPHER_ID_AES, responseKey, 256) == 0 &&
      mbedtls_gcm_crypt_and_tag(&gcm, MBEDTLS_GCM_ENCRYPT, plain.length(), body.get(), NonceSize,
          requestNonce, NonceSize, reinterpret_cast<const uint8_t *>(plain.c_str()),
          body.get() + NonceSize, TagSize, body.get() + NonceSize + plain.length()) == 0;
  mbedtls_gcm_free(&gcm);
  if (!encrypted) return ESP_FAIL;
  httpd_resp_set_type(request, "application/octet-stream");
  httpd_resp_set_hdr(request, "Cache-Control", "no-store");
  return httpd_resp_send(request, reinterpret_cast<const char *>(body.get()), size);
}

esp_err_t configure(httpd_req_t *request) {
  const size_t size = request->content_len;
  if (size <= NonceSize + TagSize || size > MaxBody + NonceSize + TagSize)
    return httpd_resp_send_err(request, HTTPD_400_BAD_REQUEST, "Invalid request size");
  std::unique_ptr<uint8_t[]> body(new (std::nothrow) uint8_t[size]);
  std::unique_ptr<uint8_t[]> plain(new (std::nothrow) uint8_t[size - NonceSize - TagSize + 1]{});
  if (!body || !plain) return ESP_FAIL;
  size_t used = 0;
  const uint32_t started = millis();
  while (used < size) {
    if (millis() - started > 3000) return ESP_FAIL;
    const int count = httpd_req_recv(request, reinterpret_cast<char *>(body.get() + used), size - used);
    if (count <= 0) return ESP_FAIL;
    used += count;
  }
  if (!decrypt(body.get(), size, plain.get()))
    return httpd_resp_send_err(request, HTTPD_403_FORBIDDEN, "Authentication failed");
  const char *json = reinterpret_cast<const char *>(plain.get());
  Json doc(strstr(json, "\\u0000") ? nullptr : cJSON_ParseWithOpts(json, nullptr, true), cJSON_Delete);
  if (cJSON_IsTrue(cJSON_GetObjectItemCaseSensitive(doc.get(), "read"))) {
    const String config = readConfig();
    return respond(request, body.get(), "{\"challenge\":\"" + hex(challenge, sizeof(challenge)) +
                   "\",\"targetSlots\":" + String(MaxTargets) + ",\"config\":" + (config.isEmpty() ? String("{}") : config) + "}");
  }

  const char *supplied = cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(doc.get(), "challenge"));
  const cJSON *config = cJSON_GetObjectItemCaseSensitive(doc.get(), "config");
  if (saved || !supplied || hex(challenge, sizeof(challenge)) != supplied || !cJSON_IsObject(config))
    return respond(request, body.get(), "{\"result\":\"invalid\"}");
  std::unique_ptr<char, decltype(&cJSON_free)> serialized(cJSON_PrintUnformatted(config), cJSON_free);
  const char *result = serialized && strlen(serialized.get()) <= 2041
      ? storeConfig(serialized.get(), false) : "INVALID";
  const bool success = strcmp(result, "OK") == 0;
  const esp_err_t sent = respond(request, body.get(), success ? "{\"result\":\"saved\"}" :
      strcmp(result, "INVALID") == 0 ? "{\"result\":\"invalid\"}" : "{\"result\":\"write_failed\"}");
  if (success) saved = true;
  return sent;
}
}

String wifiPairingCode() {
  const bool radioOff = WiFi.getMode() == WIFI_OFF;
  if (radioOff && !WiFi.mode(WIFI_STA)) return "";
  uint8_t key[KeySize];
  const String code = pairingKey(key) ? hex(key, sizeof(key)) : String();
  if (radioOff) WiFi.mode(WIFI_OFF);
  return code;
}

String setupSsid() { return ssid; }
String setupPassword() { return password; }

bool openWifiSetup() {
  if (server) return true;
  if (!WiFi.mode(WIFI_AP)) return false;
  uint8_t root[KeySize], session[8], tag[KeySize], pass[KeySize];
  esp_fill_random(session, sizeof(session));
  esp_fill_random(challenge, sizeof(challenge));
  if (!pairingKey(root) || !derive(root, 's', session, tag) || !derive(root, 'p', session, pass) ||
      !derive(root, 'q', session, requestKey) || !derive(root, 'r', session, responseKey)) return false;
  ssid = "Wakectl-" + hex(session, sizeof(session)) + hex(tag, 4);
  constexpr char alphabet[] = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  char key[9]{};
  for (size_t i = 0; i < sizeof(key) - 1; ++i) key[i] = alphabet[pass[i] & 31];
  password = key;
  saved = false;
  if (!WiFi.softAPConfig(ApAddress, ApAddress, IPAddress(255,255,255,0)) ||
      !WiFi.softAP(ssid.c_str(), password.c_str(), 1, false, 1)) return false;

  httpd_config_t config = HTTPD_DEFAULT_CONFIG();
  config.max_open_sockets = 2;
  config.lru_purge_enable = true;
  config.recv_wait_timeout = 2;
  config.send_wait_timeout = 2;
  if (httpd_start(&server, &config) != ESP_OK) return false;
  httpd_uri_t endpoint{};
  endpoint.uri = "/setup";
  endpoint.method = HTTP_POST;
  endpoint.handler = configure;
  return httpd_register_uri_handler(server, &endpoint) == ESP_OK;
}

void closeWifiSetup() {
  if (server) {
    httpd_stop(server);
    server = nullptr;
  }
  ssid = "";
  password = "";
  memset(requestKey, 0, sizeof(requestKey));
  memset(responseKey, 0, sizeof(responseKey));
  WiFi.softAPdisconnect(true);
}

bool wifiSetupOpen() { return server != nullptr; }
bool wifiSetupSaved() { return saved; }
