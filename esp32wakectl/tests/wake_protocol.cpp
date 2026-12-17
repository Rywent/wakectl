#include "../firmware/WakeProtocol.h"

#include <cassert>
#include <string>

int main() {
  const std::string id(32, 'a'), session(32, 'b');
  const int64_t now = 1800000000;
  auto accept = [&](const std::string &value) {
    return wake::validCommand(value.data(), value.size(), session.c_str(), now);
  };
  auto command = [&](const std::string &nonce, int64_t time) {
    return id + " " + nonce + " " + std::to_string(time);
  };
  assert(accept(command(session, now)));
  assert(accept(command(session, now - 30)));
  assert(!accept(command(session, now - 31)));
  assert(accept(command(session, now + 5)));
  assert(!accept(command(session, now + 6)));
  assert(!accept(command(std::string(32, 'c'), now)));
  assert(!accept(command(session, now) + "0"));
  assert(!accept("invalid"));
  const std::string probe = "probe " + id + " " + std::to_string(now);
  assert(wake::probePrefix(probe.data(), probe.size()) == 6);
  assert(wake::probePrefix(probe.data(), probe.size() - 1) == 0);
  std::string badProbe = probe;
  badProbe.back() = 'x';
  assert(wake::probePrefix(badProbe.data(), badProbe.size()) == 0);
  const std::string probeWithPc = "probe2 " + id + " " + std::to_string(now);
  assert(wake::probePrefix(probeWithPc.data(), probeWithPc.size()) == 7);
  assert(wake::probePrefix(probeWithPc.data(), probeWithPc.size() - 1) == 0);
  assert(!accept(probe));
  const std::string targetId(32, 'f');
  const std::string wrapped = "v3 " + targetId + " " + command(session, now);
  const char *body = wrapped.data();
  size_t size = wrapped.size();
  char target[wake::IdLength + 1]{};
  assert(wake::unwrapTarget(body, size, target));
  assert(targetId == target);
  assert(wake::validCommand(body, size, session.c_str(), now));
  assert(!wake::validCommand(body, size, session.c_str(), now + 31));

  const std::string malformed = "v3 " + std::string(32, 'g') + " " + probe;
  body = malformed.data();
  size = malformed.size();
  assert(!wake::unwrapTarget(body, size, target));

  body = probe.data();
  size = probe.size();
  target[0] = 0;
  assert(wake::unwrapTarget(body, size, target));
  assert(target[0] == 0 && wake::probePrefix(body, size) == 6);

  assert(wake::validHostname("broker.example.org"));
  assert(!wake::validHostname("broker.example.org:8883"));
  assert(!wake::validHostname("-broker.example.org"));
  wake::History history;
  assert(history.find(id.c_str()) == nullptr);
  history.remember(id.c_str(), "sent");
  assert(strcmp(history.find(id.c_str()), "sent") == 0);
  assert(history.find(session.c_str()) == nullptr);
  wake::History secondTarget;
  assert(secondTarget.find(id.c_str()) == nullptr);
  secondTarget.remember(id.c_str(), "failed");
  assert(strcmp(secondTarget.find(id.c_str()), "failed") == 0);
  assert(strcmp(history.find(id.c_str()), "sent") == 0);
}
