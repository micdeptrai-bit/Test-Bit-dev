#!/usr/bin/env python3
"""Hiệu ứng Motion toàn app (trừ trình phát) và trợ lý Gemini. Chạy sau cùng."""
import pathlib, re, shutil, sys

HERE = pathlib.Path(__file__).parent
APP = pathlib.Path("app/src/main/java/com/music/bitchord")
UI = pathlib.Path("sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui")

def edit(path, old, new):
    s = path.read_text(encoding="utf8")
    if s.count(old) != 1:
        sys.exit(f"::error::v113 {path.name}: cần đúng 1 chỗ {old.strip()[:70]!r}, thấy {s.count(old)}")
    path.write_text(s.replace(old, new), encoding="utf8")

def add_import(path, *names):
    s = path.read_text(encoding="utf8")
    i = s.index("\nimport ") + 1
    path.write_text(s[:i] + "".join(f"import {n}\n" for n in names if f"import {n}\n" not in s) + s[i:], encoding="utf8")

(UI / "motion").mkdir(exist_ok=True)
shutil.copy(HERE / "Motion.kt", UI / "motion" / "Motion.kt")
(APP / "agent").mkdir(exist_ok=True)
shutil.copy(HERE / "AgentDialog.kt", APP / "agent" / "AgentDialog.kt")

st = APP / "data/settings/AppSettings.kt"
edit(st, "    val pcAutomix = MutableStateFlow(false)\n",
     "    val pcAutomix = MutableStateFlow(false)\n    val motionEnabled = MutableStateFlow(true)\n    val motionAurora = MutableStateFlow(false)\n")
edit(st, '        pcAutomix.value = prefs.getBoolean("pc_automix_enabled", false)\n',
     '        pcAutomix.value = prefs.getBoolean("pc_automix_enabled", false)\n        motionEnabled.value = prefs.getBoolean("motion_enabled", true)\n        motionAurora.value = prefs.getBoolean("motion_aurora", false)\n')
edit(st, "    fun setPcAutomix(value: Boolean) {",
     '''    fun setMotionEnabled(value: Boolean) {
        motionEnabled.value = value
        prefs.edit().putBoolean("motion_enabled", value).apply()
    }

    fun setMotionAurora(value: Boolean) {
        motionAurora.value = value
        prefs.edit().putBoolean("motion_aurora", value).apply()
    }

    fun setPcAutomix(value: Boolean) {''')

main = APP / "MainActivity.kt"
edit(main, "                CompositionLocalProvider(\n                    LocalOverscrollFactory provides iosOverscrollFactory,\n",
     """                val motion by AppSettings.motionEnabled.collectAsStateWithLifecycle()
                val pressIndication = androidx.compose.foundation.LocalIndication.current
                CompositionLocalProvider(
                    com.music.bitchord.ui.motion.LocalMotion provides motion,
                    com.music.bitchord.ui.motion.LocalAgentButton provides { height -> com.music.bitchord.agent.AgentButton(height) },
                    LocalPlainIndication provides pressIndication,
                    androidx.compose.foundation.LocalIndication provides
                        if (motion) com.music.bitchord.ui.motion.SpringIndication else pressIndication,
                    LocalOverscrollFactory provides iosOverscrollFactory,
""")
# trình phát: giữ nguyên, không hiệu ứng
s = main.read_text(encoding="utf8")
start = "        NowPlayingScreen(\n            song = displayedSong,"
if s.count(start) != 1:
    sys.exit("::error::v113: không thấy lời gọi trình phát")
i = s.index(start)
j = s.index("\n        )\n", i) + len("\n        )\n")
s = s[:i] + "        com.music.bitchord.ui.motion.MotionOff(LocalPlainIndication.current) {\n" + s[i:j] + "        }\n" + s[j:]
s += "\nprivate val LocalPlainIndication = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.foundation.Indication> { error(\"indication\") }\n"
main.write_text(s, encoding="utf8")

# chuyển trang kiểu lò xo, nền cực quang
edit(main, "                                fadeIn(tween(180)) togetherWith fadeOut(tween(180))\n                            }\n                        },\n                        modifier = Modifier\n                            .hazeSource(hazeState)\n",
     """                                if (AppSettings.motionEnabled.value) {
                                    (fadeIn(tween(220)) +
                                        androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(0.85f, 380f)) { it / 14 }) togetherWith
                                        fadeOut(tween(140))
                                } else {
                                    fadeIn(tween(180)) togetherWith fadeOut(tween(180))
                                }
                            }
                        },
                        modifier = Modifier
                            .motionAurora(AppSettings.motionAurora.collectAsStateWithLifecycle().value)
                            .hazeSource(hazeState)
""")
add_import(main, "com.music.bitchord.ui.motion.motionAurora")

home = UI / "screens/HomeScreen.kt"
s = home.read_text(encoding="utf8")
a = s.index("internal fun SectionHeader(")
b = s.index("modifier = Modifier.weight(1f, fill = false),", a)
if b - a > 2000:
    sys.exit("::error::v113: không thấy tiêu đề mục")
s = s[:b] + "modifier = Modifier.weight(1f, fill = false).motionShine()," + s[b + len("modifier = Modifier.weight(1f, fill = false),"):]
home.write_text(s, encoding="utf8")
s = home.read_text(encoding="utf8")
i = s.index("internal fun ShelfCard(")
k = s.index("        modifier = modifier\n            .longPressMenuClickable(", i)
s = s[:k] + s[k:].replace("        modifier = modifier\n", "        modifier = modifier\n            .motionAppear()\n            .motionTilt()\n", 1)
home.write_text(s, encoding="utf8")
add_import(home, "com.music.bitchord.ui.motion.motionShine", "com.music.bitchord.ui.motion.motionAppear", "com.music.bitchord.ui.motion.motionTilt")

common = UI / "components/Common.kt"
edit(common, "        onSwipeToQueue = onSwipeToQueue,\n        modifier = modifier,\n    ) {\n        SongRowContent(",
     "        onSwipeToQueue = onSwipeToQueue,\n        modifier = modifier.motionAppear(),\n    ) {\n        SongRowContent(")
add_import(common, "com.music.bitchord.ui.motion.motionAppear")

sheet = APP / "ui/screens/SettingsSheet.kt"
edit(sheet, "            val pcTitle = stringResource(R.string.pc_automix)\n", '''            row("Trợ lý AI", "ai", "gemini", "agent", "tro ly") {
                var agentOpen by remember { mutableStateOf(false) }
                SettingsRow(
                    icon = SfIcons.AutoAwesome,
                    title = "Trợ lý AI",
                    subtitle = "Trò chuyện và điều khiển nhạc bằng AI",
                    trailing = {},
                    onClick = { agentOpen = true },
                )
                if (agentOpen) com.music.bitchord.agent.AgentDialog(onDismiss = { agentOpen = false })
            }
            row("Hiệu ứng Motion", "motion", "animation", "hieu ung") {
                val on by AppSettings.motionEnabled.collectAsStateWithLifecycle()
                val aurora by AppSettings.motionAurora.collectAsStateWithLifecycle()
                SettingsRow(
                    icon = SfIcons.AutoAwesome,
                    title = "Hiệu ứng Motion",
                    subtitle = "Nút nảy, thẻ nghiêng, danh sách trượt vào",
                    trailing = { IosSwitch(checked = on, onCheckedChange = AppSettings::setMotionEnabled) },
                    onClick = { AppSettings.setMotionEnabled(!on) },
                )
                SettingsRow(
                    icon = SfIcons.Waves,
                    title = "Nền cực quang",
                    subtitle = "Đẹp hơn nhưng tốn pin hơn",
                    trailing = { IosSwitch(checked = aurora, onCheckedChange = AppSettings::setMotionAurora) },
                    onClick = { AppSettings.setMotionAurora(!aurora) },
                )
            }
            val pcTitle = stringResource(R.string.pc_automix)
''')
# Trang chủ: thay nút Replay cạnh logo bằng nút trợ lý AI (Replay vẫn còn trong Thư viện)
s = home.read_text(encoding="utf8")
# Thay cả khối if, gồm cả nút chọn giọng mà bước Replay năm chèn thêm vào trong.
mark = "if (replayYear != null) {"
if s.count(mark) != 1:
    sys.exit(f"::error::v113: không thấy khối nút Replay cạnh logo ({s.count(mark)})")
a = s.index(mark)
depth, b = 0, a + len(mark) - 1
while True:
    depth += {"{": 1, "}": -1}.get(s[b], 0)
    b += 1
    if depth == 0:
        break
if "ReplayYearButton(" not in s[a:b]:
    sys.exit("::error::v113: khối tìm được không phải nút Replay")
s = s[:a] + """com.music.bitchord.ui.motion.LocalAgentButton.current?.let { agent ->
                Spacer(Modifier.width(14.dp))
                agent(logoHeight * 0.68f)
            }""" + s[b:]
home.write_text(s, encoding="utf8")
print("v113: ok")

# Màn khoá: gộp hai viên nhỏ thành MỘT viên thuốc chia đôi, viền cực quang chung nhịp.
dock = APP / "lockscreen/LockV3.kt"
if dock.exists():
    s = dock.read_text(encoding="utf8")
    a = s.index("    Row(\n        Modifier.fillMaxWidth().padding(top = 14.dp),")
    b = s.index("/** Chạm để chạy")
    s = s[:a] + '''    val phase = com.music.bitchord.ui.motion.rememberAuroraPhase()
    val capsule = androidx.compose.foundation.shape.RoundedCornerShape(50)
    Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
        Box(
            Modifier.drawWithContent {
                drawContent()
                val shift = phase.value * size.width * 2f
                drawRoundRect(
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        com.music.bitchord.ui.motion.AuroraColors,
                        androidx.compose.ui.geometry.Offset(shift, 0f),
                        androidx.compose.ui.geometry.Offset(shift + size.width, size.height),
                        androidx.compose.ui.graphics.TileMode.Repeated,
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()),
                )
            },
        ) {
            GlassSurface(glass = glass, shape = capsule, tint = 0.10f, showCover = false, modifier = Modifier.size(145.dp, 40.dp)) {
                Row(Modifier.size(145.dp, 40.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    DockButton(glass, LockOptions.left, torchOn, ::run) { LockOptions.left = it; LockOptions.save(c) }
                    Box(Modifier.size(1.dp, 22.dp).background(Color.White.copy(alpha = 0.35f)))
                    DockButton(glass, LockOptions.right, torchOn, ::run) { LockOptions.right = it; LockOptions.save(c) }
                }
            }
        }
    }
}

''' + s[b:]
    # bỏ lớp kính riêng của từng nửa
    head = re.search(r"^        GlassSurface\(glass = glass, shape = [^\n]*Modifier\.size\(72\.dp, 40\.dp\)\) \{\n", s, re.M)
    if not head:
        sys.exit("::error::v113: không thấy nút dưới màn khoá")
    end = s.index("\n        }\n", head.end())
    inner = "".join(l[4:] + "\n" for l in s[head.end():end].split("\n"))
    s = s[:head.start()] + inner + s[end + len("\n        }\n"):]
    dock.write_text(s, encoding="utf8")
    add_import(dock, "androidx.compose.ui.draw.drawWithContent")
    print("v113 dock: ok")
