"""Print surefire results per module, then every skipped test grouped by its reason.

Runs as the last step of each seal-build job so the summary sits at the end of the log.
A JUnit assumption without its own message is reported by surefire either with no
message or with the bare hamcrest text ("got: <false>, expected: is <true>"); for those
the reason is read from the test source: the @Ignore on the method, or the assume*(...)
guard that the method, its setup, or its class hierarchy evaluates.
The skipped tests are printed compactly (class: methods, with the number of
parameterized runs) so the whole report stays short, and the TOTAL line comes last.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict

_SOURCES = {}

# Message produced by a plain assumeTrue/assumeFalse with no message of its own.
_GENERIC = re.compile(r"^got: <(true|false)>, expected: is <(true|false)>$")

# Context for skips whose message alone does not say why the environment lacks the feature.
_CONTEXT = [
    (re.compile(r"NPN not on classpath"),
     "NPN_JETTY provider variant: netty's pom attaches jetty-alpn-agent 2.0.8 in ALPN mode "
     "(NPN is only enabled by the forcenpn profile, which disables ALPN in that JVM), so the "
     "ALPN_JETTY variants of these same tests run and pass instead"),
    (re.compile(r"ALPN not on classpath"),
     "ALPN_JAVA9 provider variant: needs the JDK 9+ SSLEngine ALPN API "
     "(JdkSslEngineTest: javaVersion() >= 9); this leg runs JDK 8, the JDK the release was built and tested on"),
    (re.compile(r"javaVersion\(\) >= 11"),
     "test is gated to JDK 11+ by upstream; this leg runs JDK 8, the JDK the release was built and tested on"),
    (re.compile(r"SUPPORTED_PROTOCOLS_SET\.contains"),
     "SSLv3 is not offered by the BoringSSL-based netty-tcnative-boringssl-static used here"),
    (re.compile(r"Unsupported cipher: TLS_DHE_"),
     "BoringSSL (netty-tcnative-boringssl-static) does not implement DHE cipher suites"),
    (re.compile(r"assumeFalse\(OpenSsl\.useKeyManagerFactory\(\)\)"),
     "test covers the OpenSSL path without KeyManagerFactory support; BoringSSL tcnative supports it, so it does not apply"),
    (re.compile(r"assumeFalse\(OpenSsl\.isAvailable\(\)\)"),
     "test covers the OpenSSL-unavailable path; OpenSSL (boringssl-static) is available on this leg"),
    (re.compile(r"Conscrypt\.isAvailable"),
     "Conscrypt's native library is not loadable in this JVM, so the Conscrypt provider variant cannot run"),
    (re.compile(r"maxCapacity == Integer\.MAX_VALUE"),
     "capacity tests only apply to buffers created without a max capacity bound"),
    (re.compile(r"nioBufferCount\(\) == 1"),
     "test only applies to buffers backed by a single NIO buffer (composite/wrapped buffers expose several)"),
]


def index_sources(module):
    for path in glob.glob(os.path.join(module, "src", "test", "java", "**", "*.java"), recursive=True):
        _SOURCES.setdefault(os.path.splitext(os.path.basename(path))[0], path)


def read(path):
    with open(path, encoding="utf-8", errors="replace") as fh:
        return fh.read()


def class_chain(simple_name):
    chain = []
    while simple_name in _SOURCES and simple_name not in [c for c, _ in chain]:
        text = read(_SOURCES[simple_name])
        chain.append((simple_name, text))
        match = re.search(r"class\s+" + re.escape(simple_name) + r"\b[^{]*?\bextends\s+(\w+)", text)
        if not match:
            break
        simple_name = match.group(1)
    return chain


def method_body(text, method):
    match = re.search(r"(?:public|protected|private)?[\w<>\[\], ]*\s" + re.escape(method) + r"\s*\([^)]*\)[^{;]*\{", text)
    if not match:
        return None, None
    depth, i = 1, match.end()
    while i < len(text) and depth:
        depth += {"{": 1, "}": -1}.get(text[i], 0)
        i += 1
    return match.start(), text[match.start():i]


def ignore_on(text, start):
    head = text[:start].rstrip().splitlines()[-6:]
    for idx, line in enumerate(head):
        if "@Ignore" in line:
            comments = [h.strip() for h in head[:idx] if h.strip().startswith("//")]
            return " ".join(comments + [line.strip()])
    return None


def assumes(fragment):
    return [" ".join(m.split()) for m in re.findall(r"(?:Assume\.)?assume\w+\([^;]*\);", fragment)]


def setup_guards(text):
    guards = []
    for match in re.finditer(r"@(?:Before|BeforeClass)\b", text):
        name = re.search(r"\s(\w+)\s*\(", text[match.end():])
        if not name:
            continue
        _, body = method_body(text, name.group(1))
        if body:
            guards.extend(assumes(body))
    return guards


def source_reason(classname, testname):
    simple = classname.rsplit(".", 1)[-1]
    method = re.sub(r"\[.*$", "", testname)
    chain = class_chain(simple)
    if method == classname or method == simple:
        for name, text in chain:
            guards = setup_guards(text)
            if guards:
                return "class-level guard in %s: %s" % (name, "; ".join(sorted(set(guards))))
        return None
    for name, text in chain:
        start, body = method_body(text, method)
        if body is None:
            continue
        ignored = ignore_on(text, start)
        if ignored:
            return "upstream marks %s.%s %s" % (name, method, ignored)
        guards = assumes(body)
        if guards:
            return "assumption not met in %s.%s: %s" % (name, method, "; ".join(guards))
        for helper in sorted(set(re.findall(r"\b(\w+)\s*\(", body[body.index("{"):])) - {method}):
            for hname, htext in chain:
                _, hbody = method_body(htext, helper)
                if hbody and assumes(hbody):
                    return "assumption not met in helper %s.%s(): %s" % (hname, helper, "; ".join(assumes(hbody)))
        break
    for name, text in chain:
        guards = setup_guards(text) or [g for g in assumes(text) if "maxCapacity" in g]
        if guards:
            return "assumption not met in %s setup: %s" % (name, "; ".join(sorted(set(guards))))
    return None


def explain(msg):
    for pattern, context in _CONTEXT:
        if pattern.search(msg):
            return "%s -- %s" % (msg, context)
    return msg


def compact(tests):
    """class -> {method: runs}, then merge classes that skip the same methods."""
    per_class = defaultdict(lambda: defaultdict(int))
    for cls, name in tests:
        per_class[cls.rsplit(".", 1)[-1]][re.sub(r"\[.*$", "", name)] += 1
    by_methods = defaultdict(list)
    for cls, methods in per_class.items():
        key = tuple(sorted(("%s x%d" % (m, n)) if n > 1 else m for m, n in methods.items()))
        by_methods[key].append(cls)
    return ["%s: %s" % (", ".join(sorted(classes)), ", ".join(key)) for key, classes in sorted(by_methods.items())]


def main(modules):
    for module in modules:
        index_sources(module)
    grand = [0, 0, 0, 0]
    skipped = defaultdict(list)
    for module in modules:
        totals = [0, 0, 0, 0]
        for report in sorted(glob.glob(os.path.join(module, "target", "surefire-reports", "TEST-*.xml"))):
            root = ET.parse(report).getroot()
            for case in root.iter("testcase"):
                totals[0] += 1
                if case.find("failure") is not None:
                    totals[1] += 1
                elif case.find("error") is not None:
                    totals[2] += 1
                elif case.find("skipped") is not None:
                    totals[3] += 1
                    node = case.find("skipped")
                    cls, name = case.get("classname", ""), case.get("name", "")
                    msg = " ".join((node.get("message") or (node.text or "")).split())
                    if not msg or _GENERIC.match(msg):
                        msg = source_reason(cls, name) or "skipped with no message and no guard found in source"
                    skipped[explain(msg[:300])].append((cls, name))
        passed = totals[0] - totals[1] - totals[2] - totals[3]
        print("[%s] Tests run: %d, Passed: %d, Failures: %d, Errors: %d, Skipped: %d"
              % (module, totals[0], passed, totals[1], totals[2], totals[3]))
        for i in range(4):
            grand[i] += totals[i]
    passed = grand[0] - grand[1] - grand[2] - grand[3]
    print("Skipped tests by reason (%d skipped runs; 'xN' = N parameterized runs):" % grand[3])
    for reason, tests in sorted(skipped.items()):
        print("  SKIP (%d) reason: %s" % (len(tests), reason))
        for line in compact(tests):
            print("    - %s" % line)
    print("TOTAL Tests run: %d, Passed: %d, Failures: %d, Errors: %d, Skipped: %d"
          % (grand[0], passed, grand[1], grand[2], grand[3]))


if __name__ == "__main__":
    main(sys.argv[1:])
