#!/usr/bin/env python3
"""Regenerates app/src/main/baseline-prof.txt from compiled Kotlin classes.

No device is available for a Macrobenchmark, so the profile is derived statically: every method of the
classes on the cold-start -> projects -> chat -> streaming path gets an HSPL rule, plus a class rule.
Run after `./gradlew compileOnlineDebugKotlin`:
    python3 scripts/gen_baseline_profile.py app/build/tmp/kotlin-classes/onlineDebug > app/src/main/baseline-prof.txt
R8 rewrites the rules to the obfuscated names in the release build (assets/dexopt/baseline.prof).
"""
import glob
import os
import struct
import sys

# Top-level class names (before any '$') on the start/projects/chat/streaming path.
PATH = {
    "com/jarves/mh/MainActivity",
    # app shell, projects, workspace chrome, chat, drawer, model sheet, settings entry points
    "com/jarves/mh/ui/PocketDevAppKt", "com/jarves/mh/ui/RootScreen", "com/jarves/mh/ui/WorkspaceTab",
    "com/jarves/mh/ui/StartupScreensKt", "com/jarves/mh/ui/StartupStage", "com/jarves/mh/ui/AppComponentsKt",
    "com/jarves/mh/ui/ProjectsScreenKt", "com/jarves/mh/ui/WorkspaceScreenKt", "com/jarves/mh/ui/ChatScreenKt",
    "com/jarves/mh/ui/ConversationDrawerKt", "com/jarves/mh/ui/ConversationDrawerModelKt", "com/jarves/mh/ui/DrawerChat",
    "com/jarves/mh/ui/DrawerGroup", "com/jarves/mh/ui/DrawerListing", "com/jarves/mh/ui/DrawerUiSeed",
    "com/jarves/mh/ui/ChatIndexStore", "com/jarves/mh/ui/ChatIndexStoreKt", "com/jarves/mh/ui/ChatMeta", "com/jarves/mh/ui/ChatAge",
    "com/jarves/mh/ui/ChatRowActions", "com/jarves/mh/ui/ModelSheetKt", "com/jarves/mh/ui/ModelSheetState",
    "com/jarves/mh/ui/ModelNames", "com/jarves/mh/ui/ModelNamesKt", "com/jarves/mh/ui/ModelName", "com/jarves/mh/ui/ModelFamily",
    "com/jarves/mh/ui/ModelLabelsKt", "com/jarves/mh/ui/ComposerModel", "com/jarves/mh/ui/SignInBannerKt",
    "com/jarves/mh/ui/ConnectivityKt", "com/jarves/mh/ui/HarnessCardsKt", "com/jarves/mh/ui/TurnChangesCardKt",
    "com/jarves/mh/ui/ComposableSingletons", "com/jarves/mh/ui/LocaleHelper", "com/jarves/mh/ui/LocalizedContext",
    "com/jarves/mh/ui/HapticKind", "com/jarves/mh/ui/AppStrings", "com/jarves/mh/ui/TurnStrings",
    # state + view model + harness on the send/stream path
    "com/jarves/mh/ui/AppUiState", "com/jarves/mh/ui/MainViewModel", "com/jarves/mh/ui/MainViewModelKt",
    "com/jarves/mh/ui/AgentTurnReducer", "com/jarves/mh/ui/AgentTurnStream", "com/jarves/mh/ui/LiveStream",
    "com/jarves/mh/ui/StreamScheduler", "com/jarves/mh/ui/ChatHarness", "com/jarves/mh/ui/ChatHarnessKt",
    "com/jarves/mh/ui/ChatHarnessActions", "com/jarves/mh/ui/HarnessHost", "com/jarves/mh/ui/HarnessState",
    "com/jarves/mh/ui/TurnCheckpoints", "com/jarves/mh/ui/TurnCheckpointHost", "com/jarves/mh/ui/TurnRef",
    "com/jarves/mh/ui/QueuedFollowUp", "com/jarves/mh/ui/TranscriptWrite",
    # markdown + code highlighting (streaming render)
    "com/jarves/mh/ui/MarkdownTextKt", "com/jarves/mh/ui/MarkdownParserKt", "com/jarves/mh/ui/MarkdownHighlightKt",
    "com/jarves/mh/ui/MarkdownBlock", "com/jarves/mh/ui/IncrementalMarkdownParser", "com/jarves/mh/ui/CodeHighlightCache",
    "com/jarves/mh/ui/StreamingCodeHighlighter",
    # agy runtime bridge and stream parsing
    "com/jarves/mh/runtime/AntigravityRuntimeBridge", "com/jarves/mh/runtime/AntigravityRuntimeBridgeKt",
    "com/jarves/mh/runtime/AntigravityEventParser", "com/jarves/mh/runtime/AntigravityParsedEvent",
    "com/jarves/mh/runtime/AntigravityAuthController", "com/jarves/mh/runtime/AntigravityAuthControllerKt",
    "com/jarves/mh/runtime/AntigravityAuthState", "com/jarves/mh/runtime/AntigravityAuthStatus",
    "com/jarves/mh/runtime/AntigravityModelParser", "com/jarves/mh/runtime/AgyEffort", "com/jarves/mh/runtime/RuntimeBridge",
    "com/jarves/mh/runtime/RuntimeBridgeKt", "com/jarves/mh/runtime/AgentRegistry", "com/jarves/mh/runtime/AgentDriver",
    "com/jarves/mh/runtime/BuiltInAgentDriver", "com/jarves/mh/runtime/InstalledRuntime", "com/jarves/mh/runtime/NativeSpawn",
    "com/jarves/mh/runtime/NativeSpawnProcess", "com/jarves/mh/runtime/ReachabilityMonitor", "com/jarves/mh/runtime/ReachabilityPolicy",
    "com/jarves/mh/runtime/RuntimeSetupController", "com/jarves/mh/runtime/RuntimeSetupSnapshot",
    "com/jarves/mh/runtime/RuntimeSetupStatus", "com/jarves/mh/runtime/RuntimeExecutionService",
    "com/jarves/mh/runtime/RuntimeLaunchConfig", "com/jarves/mh/runtime/RuntimeLaunchConfigBuilder",
    "com/jarves/mh/runtime/CheckpointStore", "com/jarves/mh/runtime/WorkspaceCheckpoints", "com/jarves/mh/runtime/BoundedFileReadsKt",
}
# Whole packages on the path (small, all used while chatting).
PACKAGES = ("com/jarves/mh/ui/theme/", "com/jarves/mh/ui/design/", "com/jarves/mh/data/", "com/jarves/mh/model/",
            "com/jarves/mh/harness/", "com/jarves/mh/session/")

# Compose classes on the chat/streaming render path that the libraries' own profiles may not cover.
COMPOSE = """\
HSPLandroidx/compose/foundation/lazy/LazyListState;->**(**)**
HSPLandroidx/compose/foundation/lazy/LazyListMeasureKt;->**(**)**
HSPLandroidx/compose/foundation/lazy/LazyListKt;->**(**)**
HSPLandroidx/compose/foundation/text/BasicTextKt;->**(**)**
HSPLandroidx/compose/foundation/text/modifiers/TextAnnotatedStringNode;->**(**)**
HSPLandroidx/compose/foundation/text/modifiers/MultiParagraphLayoutCache;->**(**)**
HSPLandroidx/compose/foundation/text/selection/SelectionContainerKt;->**(**)**
HSPLandroidx/compose/foundation/ScrollKt;->**(**)**
HSPLandroidx/compose/ui/text/AnnotatedString;->**(**)**
HSPLandroidx/compose/ui/text/AnnotatedString$Builder;->**(**)**
HSPLandroidx/compose/ui/text/MultiParagraph;->**(**)**
HSPLandroidx/compose/ui/text/platform/AndroidParagraph;->**(**)**
HSPLandroidx/compose/material3/ModalBottomSheetKt;->**(**)**
HSPLandroidx/compose/material3/NavigationDrawerKt;->**(**)**
HSPLandroidx/compose/material3/TextFieldImplKt;->**(**)**
"""


def parse_class(path):
    b = open(path, "rb").read()
    n = struct.unpack(">H", b[8:10])[0]
    i, k, cp = 10, 1, [None] * n
    while k < n:
        tag = b[i]
        if tag == 1:
            ln = struct.unpack(">H", b[i + 1:i + 3])[0]
            cp[k] = b[i + 3:i + 3 + ln].decode("utf-8", "replace")
            i += 3 + ln
        elif tag in (3, 4):
            i += 5
        elif tag in (5, 6):
            i += 9
            k += 1
        elif tag in (7, 8, 16, 19, 20):
            cp[k] = struct.unpack(">H", b[i + 1:i + 3])[0]
            i += 3
        elif tag in (9, 10, 11, 12, 17, 18):
            i += 5
        elif tag == 15:
            i += 4
        else:
            raise ValueError("constant tag %d in %s" % (tag, path))
        k += 1
    this = struct.unpack(">H", b[i + 2:i + 4])[0]
    name = cp[cp[this]]
    i += 6
    i += 2 + 2 * struct.unpack(">H", b[i:i + 2])[0]
    methods = []
    for collect in (False, True):
        count = struct.unpack(">H", b[i:i + 2])[0]
        i += 2
        for _ in range(count):
            acc, ni, di, ac = struct.unpack(">HHHH", b[i:i + 8])
            i += 8
            for _ in range(ac):
                i += 6 + struct.unpack(">I", b[i + 2:i + 6])[0]
            if collect and not acc & 0x0500:  # skip abstract and native
                methods.append((cp[ni], cp[di]))
    return name, methods


def main(root):
    out = [
        "# Outlaw baseline profile: AOT hints for cold start -> projects -> chat -> streaming render.",
        "# Generated by scripts/gen_baseline_profile.py from the compiled classes (no device for a Macrobenchmark).",
        "# The Compose/AndroidX libraries ship their own profiles; AGP merges them with this one.",
    ]
    rules = []
    for path in sorted(glob.glob(os.path.join(root, "com/jarves/mh/**/*.class"), recursive=True)):
        name, methods = parse_class(path)
        if name.split("$")[0] not in PATH and not name.startswith(PACKAGES):
            continue
        rules.append("L%s;" % name)
        rules.extend("HSPL%s;->%s%s" % (name, m, d) for m, d in methods)
    out.extend(rules)
    out.append("# Compose render path")
    out.extend(COMPOSE.strip().splitlines())
    sys.stdout.write("\n".join(out) + "\n")


if __name__ == "__main__":
    main(sys.argv[1])
