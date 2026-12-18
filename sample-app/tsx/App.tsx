import { effect, host, mount, Scroll, signal, Text, View } from "nsh";
import { Dialog } from "nsh/base";

interface SceneItem {
  id: string;
  title: string;
  subtitle: string;
  badge: string;
  mode: "vr_180_sbs" | "cinema_2d";
  accent: string;
}

const SCENES: SceneItem[] = [
  {
    id: "alpine-8k",
    title: "Alpine Sunrise 8K",
    subtitle: "Stereoscopic 180° SBS · 8192×4096 · 60fps",
    badge: "8K 180° VR",
    mode: "vr_180_sbs",
    accent: "#38bdf8",
  },
  {
    id: "nebula-imax",
    title: "Deep Nebula Theater",
    subtitle: "Curved IMAX Screen · Progressive Passthrough Dimming",
    badge: "2D IMAX",
    mode: "cinema_2d",
    accent: "#a78bfa",
  },
  {
    id: "coral-reef",
    title: "Pacific Coral Sanctuary",
    subtitle: "Stereoscopic 180° SBS · Spatial Ambisonics",
    badge: "8K 180° VR",
    mode: "vr_180_sbs",
    accent: "#34d399",
  },
  {
    id: "tokyo-night",
    title: "Shibuya Rain Walk",
    subtitle: "HDR Cinema Panel · Multi-Window Companion",
    badge: "4K HDR",
    mode: "cinema_2d",
    accent: "#fb7185",
  },
];

function App() {
  const activeTab = signal<"gallery" | "windows" | "about">("gallery");
  const selectedScene = signal<SceneItem | null>(null);
  const stageStatus = signal<string>("Shared Space · Multi-Window Ready");

  effect(() => {
    const tab = activeTab();
    void host
      .call("spatial.toolbar.set", {
        items: [
          { id: "gallery", label: "空间片库", selected: tab === "gallery", badge: "4" },
          { id: "windows", label: "多窗工作台", selected: tab === "windows" },
          { id: "about", label: "架构说明", selected: tab === "about" },
        ],
      })
      .catch(() => undefined);
  });

  host.on("spatial.toolbar.select", (payload: unknown) => {
    const id = payload && typeof payload === "object" ? (payload as Record<string, unknown>).id : null;
    if (id === "gallery" || id === "windows" || id === "about") {
      activeTab.set(id);
    }
  });

  host.on("spatial.stage.event", (payload: unknown) => {
    const action = payload && typeof payload === "object" ? (payload as Record<string, unknown>).action : null;
    if (action === "closed") {
      stageStatus.set("Shared Space · Returned from Full Space");
    }
  });

  const openInspectorWindow = (item: SceneItem) => {
    void host
      .call("appWindow.configure", {
        id: "inspector",
        role: "secondary",
        title: item.title,
        width: 840,
        height: 680,
        frostedGlass: true,
      })
      .catch(() => undefined);
    selectedScene.set(item);
  };

  const launchStage = (item: SceneItem) => {
    stageStatus.set(`Full Space Stage · ${item.title} (${item.badge})`);
    void host
      .call("spatial.stage.open", {
        mode: item.mode,
        title: item.title,
        subtitle: item.subtitle,
        playing: true,
        positionMs: 18000,
        durationMs: 180000,
        immersion: item.mode === "vr_180_sbs" ? 100 : 85,
        aspectRatio: 16 / 9,
      })
      .catch(() => undefined);
  };

  return (
    <View style={{ flex: 1, padding: 28, backgroundColor: "#10141f" }}>
      <View
        nativeID="nsh:z:8"
        style={{
          flexDirection: "row",
          justifyContent: "space-between",
          alignItems: "center",
          padding: 20,
          borderRadius: 22,
          backgroundColor: "rgba(15,23,42,0.52)",
          borderWidth: 1,
          borderColor: "rgba(255,255,255,0.16)",
          marginBottom: 22,
        }}
      >
        <View>
          <Text style={{ color: "#f8fafc", fontSize: 26, fontWeight: "700" }}>
            NSH Spatial · PICO OS 6
          </Text>
          <Text style={{ color: "#cbd5e1", fontSize: 14, marginTop: 4 }}>
            Single TSX Codebase → 100% Native Jetpack Compose Spatial UI + Multi-Window
          </Text>
        </View>
        <View
          nativeID="nsh:z:12"
          style={{
            paddingHorizontal: 16,
            paddingVertical: 10,
            borderRadius: 999,
            backgroundColor: "rgba(56,189,248,0.22)",
          }}
        >
          <Text style={{ color: "#7dd3fc", fontSize: 13, fontWeight: "600" }}>
            {stageStatus()}
          </Text>
        </View>
      </View>

      <Scroll style={{ flex: 1 }}>
        <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 18 }}>
          {SCENES.map((item) => (
            <View
              testID={`card-${item.id}`}
              nativeID="nsh:z:14"
              role="button"
              onPress={() => openInspectorWindow(item)}
              style={{
                width: 580,
                padding: 22,
                borderRadius: 24,
                backgroundColor: "rgba(255,255,255,0.10)",
                borderWidth: 1,
                borderColor: "rgba(255,255,255,0.16)",
              }}
            >
              <View style={{ flexDirection: "row", justifyContent: "space-between", alignItems: "center" }}>
                <Text style={{ color: "#ffffff", fontSize: 21, fontWeight: "700" }}>
                  {item.title}
                </Text>
                <View
                  style={{
                    paddingHorizontal: 12,
                    paddingVertical: 5,
                    borderRadius: 999,
                    backgroundColor: "rgba(255,255,255,0.14)",
                  }}
                >
                  <Text style={{ color: item.accent, fontSize: 12, fontWeight: "700" }}>
                    {item.badge}
                  </Text>
                </View>
              </View>

              <Text style={{ color: "#cbd5e1", fontSize: 14, marginTop: 10 }}>
                {item.subtitle}
              </Text>

              <View style={{ flexDirection: "row", gap: 12, marginTop: 18 }}>
                <View
                  role="button"
                  onPress={() => openInspectorWindow(item)}
                  style={{
                    paddingHorizontal: 16,
                    paddingVertical: 10,
                    borderRadius: 14,
                    backgroundColor: "rgba(255,255,255,0.14)",
                  }}
                >
                  <Text style={{ color: "#f8fafc", fontSize: 14, fontWeight: "600" }}>
                    独立空间详情窗
                  </Text>
                </View>
                <View
                  role="button"
                  onPress={() => launchStage(item)}
                  style={{
                    paddingHorizontal: 16,
                    paddingVertical: 10,
                    borderRadius: 14,
                    backgroundColor: "rgba(56,189,248,0.28)",
                  }}
                >
                  <Text style={{ color: "#e0f2fe", fontSize: 14, fontWeight: "700" }}>
                    进入 Full Space 沉浸
                  </Text>
                </View>
              </View>
            </View>
          ))}
        </View>
      </Scroll>

      {/* Independent Secondary PICO WindowContainer promoted automatically via testID/nativeID="nsh:app-window:inspector" */}
      <Dialog
        open={selectedScene() !== null}
        testID="nsh:app-window:inspector"
        animation="fade"
        onCancel={() => selectedScene.set(null)}
        style={{ flex: 1 }}
      >
        <If when={selectedScene()}>
          {(scene) => (
            <View nativeID="nsh:app-window:inspector" style={{ flex: 1, padding: 26, backgroundColor: "#0f172a" }}>
              <Text style={{ color: "#7dd3fc", fontSize: 13, fontWeight: "700" }}>
                独立空间窗口 (WindowContainer · Side-by-Side)
              </Text>
              <Text style={{ color: "#ffffff", fontSize: 26, fontWeight: "700", marginTop: 8 }}>
                {scene().title}
              </Text>
              <Text style={{ color: "#cbd5e1", fontSize: 15, marginTop: 10 }}>
                {scene().subtitle}
              </Text>
              <View
                nativeID="nsh:z:10"
                style={{
                  marginTop: 22,
                  padding: 18,
                  borderRadius: 18,
                  backgroundColor: "rgba(255,255,255,0.09)",
                }}
              >
                <Text style={{ color: "#e2e8f0", fontSize: 14 }}>
                  • 可在 3D 空间自由拖拽与主片库窗口并排摆放{"\n"}
                  • 任意缩放窗口尺寸时实时触发 Native.rootSize → Taffy 独立重排{"\n"}
                  • 关闭此窗口仅销毁当前子树，主窗口与状态机零中断
                </Text>
              </View>
              <View style={{ flexDirection: "row", gap: 14, marginTop: 26 }}>
                <View
                  role="button"
                  onPress={() => launchStage(scene())}
                  style={{
                    paddingHorizontal: 20,
                    paddingVertical: 12,
                    borderRadius: 16,
                    backgroundColor: "rgba(56,189,248,0.32)",
                  }}
                >
                  <Text style={{ color: "#ffffff", fontSize: 15, fontWeight: "700" }}>
                    立即进入 {scene().badge} 舞台
                  </Text>
                </View>
                <View
                  role="button"
                  onPress={() => selectedScene.set(null)}
                  style={{
                    paddingHorizontal: 20,
                    paddingVertical: 12,
                    borderRadius: 16,
                    backgroundColor: "rgba(255,255,255,0.14)",
                  }}
                >
                  <Text style={{ color: "#e2e8f0", fontSize: 15, fontWeight: "600" }}>
                    关闭详情窗
                  </Text>
                </View>
              </View>
            </View>
          )}
        </If>
      </Dialog>
    </View>
  );
}

mount(App);
