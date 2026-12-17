#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>

namespace wake {
constexpr size_t IdLength = 32;
constexpr size_t CommandLength = 76;
constexpr int64_t MaxAge = 30;
constexpr int64_t ClockSkew = 5;

inline bool hexId(const char *text) {
  for (size_t i = 0; i < IdLength; ++i) {
    char c = text[i];
    if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
  }
  return true;
}

inline bool unwrapTarget(const char *&body, size_t &size, char *target) {
  if (size < 3 || memcmp(body, "v3 ", 3) != 0) return true;
  constexpr size_t offset = 3 + IdLength + 1;
  if (size <= offset || body[offset - 1] != ' ' || !hexId(body + 3)) return false;
  memcpy(target, body + 3, IdLength);
  target[IdLength] = 0;
  body += offset;
  size -= offset;
  return true;
}

inline bool freshTimestamp(const char *text, int64_t now) {
  int64_t timestamp = 0;
  for (size_t i = 0; i < 10; ++i) {
    if (text[i] < '0' || text[i] > '9') return false;
    timestamp = timestamp * 10 + text[i] - '0';
  }
  return now > 1700000000 && timestamp >= now - MaxAge && timestamp <= now + ClockSkew;
}

inline bool validCommand(const char *body, size_t size, const char *session, int64_t now) {
  return size == CommandLength && body[32] == ' ' && body[65] == ' ' &&
      hexId(body) && hexId(body + 33) && memcmp(body + 33, session, IdLength) == 0 &&
      freshTimestamp(body + 66, now);
}

inline size_t probePrefix(const char *body, size_t size) {
  const size_t prefix = size == 49 && memcmp(body, "probe ", 6) == 0 ? 6 :
      size == 50 && memcmp(body, "probe2 ", 7) == 0 ? 7 : 0;
  if (!prefix || !hexId(body + prefix) || body[prefix + IdLength] != ' ') return 0;
  for (size_t i = prefix + IdLength + 1; i < size; ++i) {
    if (body[i] < '0' || body[i] > '9') return 0;
  }
  return prefix;
}

inline bool validHostname(const char *name) {
  const size_t size = strlen(name);
  if (!size || size > 253) return false;
  unsigned labelSize = 0;
  for (size_t i = 0; i <= size; ++i) {
    const char c = name[i];
    if (c == '.' || c == '\0') {
      if (!labelSize || labelSize > 63 || name[i - 1] == '-') return false;
      labelSize = 0;
    } else {
      const bool alnum = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
      if (!alnum && (c != '-' || !labelSize)) return false;
      ++labelSize;
    }
  }
  return true;
}

struct Result {
  char id[IdLength + 1]{};
  const char *code = nullptr;
};

class History {
  // At most one execution per 1500 ms. 32 entries cover the complete validity window.
  Result entries[32];
  size_t next = 0;
 public:
  const char *find(const char *id) const {
    for (const Result &entry : entries) {
      if (entry.code && memcmp(entry.id, id, IdLength) == 0) return entry.code;
    }
    return nullptr;
  }

  void remember(const char *id, const char *code) {
    memcpy(entries[next].id, id, IdLength);
    entries[next].code = code;
    next = (next + 1) % 32;
  }
};
}
