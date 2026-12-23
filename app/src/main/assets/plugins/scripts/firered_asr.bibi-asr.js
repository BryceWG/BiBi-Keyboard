// plugins/firered_asr/index.ts
function l(en, zhCN, zhTW, ja, ar) {
  return { default: en, "zh-CN": zhCN, "zh-TW": zhTW, ja, ar };
}
var KEEP_ALIVE_OPTIONS = [
  {
    value: "0",
    label: l(
      "No keep-alive (unload after recognition)",
      "不保留（识别后立即卸载）",
      "不保留（識別後立即卸載）",
      "保持しない（認識後にアンロード）",
      "بدون إبقاء (إلغاء التحميل بعد التعرّف)"
    )
  },
  {
    value: "5",
    label: l("5 minutes", "5 分钟", "5 分鐘", "5 分", "5 دقائق")
  },
  {
    value: "15",
    label: l("15 minutes", "15 分钟", "15 分鐘", "15 分", "15 دقيقة")
  },
  {
    value: "30",
    label: l("30 minutes", "30 分钟", "30 分鐘", "30 分", "30 دقيقة")
  },
  {
    value: "-1",
    label: l(
      "Always keep (until parameters change)",
      "始终保持（直到参数变更）",
      "始終保持（直到參數變更）",
      "常に保持（パラメータ変更まで）",
      "إبقاء دائماً (حتى تتغيّر المعلمات)"
    )
  }
];
var plugin = {
  manifest: {
    id: "firered_asr",
    runtime: "local_sherpa",
    name: l(
      "FireRedASR V2",
      "FireRedASR V2",
      "FireRedASR V2",
      "FireRedASR V2",
      "FireRedASR V2"
    ),
    description: l(
      "Offline Chinese / English FireRedASR V2 CTC speech recognition with pseudo-streaming preview and punctuation.",
      "基于 FireRedASR V2 CTC 的中英双语离线语音识别，支持伪流式预览与标点。",
      "基於 FireRedASR V2 CTC 的中英雙語離線語音辨識，支援偽流式預覽與標點。",
      "FireRedASR V2 CTC による中国語・英語オフライン音声認識（疑似ストリーミングプレビューと句読点付き）。",
      "تعرّف على الكلام الصيني / الإنجليزي دون اتصال عبر FireRedASR V2 CTC، مع معاينة شبه البث والترقيم."
    ),
    author: "BiBi-Keyboard",
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["local", "pseudo_streaming"],
    capabilities: ["batch", "local", "pseudo_streaming", "backup_candidate"],
    allowedDomains: [],
    localSherpa: {
      family: "offline_fire_red_asr_ctc",
      familyConfigClass: "com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig",
      modelConfigProperty: ["fireRedAsrCtc", "fire_red_asr_ctc"],
      storageRoot: "firered_asr",
      variantConfigKey: "variant",
      supportsPseudoStreaming: true,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled",
        pseudoStream: "pseudoStream"
      },
      finalizeText: {
        chineseItnConfigKey: "useItn",
        offlinePunctuation: true
      },
      bindings: [
        {
          target: "family",
          fields: ["model"],
          source: { kind: "file", slot: "model" }
        },
        {
          target: "model",
          fields: ["tokens"],
          source: { kind: "file", slot: "tokens" }
        },
        {
          target: "model",
          fields: ["numThreads", "num_threads"],
          source: { kind: "config", key: "numThreads" },
          cast: "int"
        },
        {
          target: "model",
          fields: ["provider"],
          source: { kind: "const", value: "cpu" }
        },
        {
          target: "model",
          fields: ["debug"],
          source: { kind: "const", value: false }
        }
      ],
      variants: [
        {
          id: "ctc-int8",
          label: l(
            "Zh + En CTC (INT8) · ~740 MB",
            "中英双语 CTC（INT8，约 740 MB）",
            "中英雙語 CTC（INT8，約 740 MB）",
            "中国語＋英語 CTC（INT8・約 740 MB）",
            "صيني + إنجليزي CTC (INT8، حوالي 740 MB)"
          ),
          subDir: "ctc-int8",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25.zip",
          estimatedSizeMb: 740,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 79172,
              sha256: "1bc613de2112d257e61a349c3e72d1b1a9cf19c33d3ca954197ad2171e5ea07b"
            },
            {
              slot: "model",
              fileName: "model.int8.onnx",
              sizeBytes: 775861420,
              sha256: "ca3dbabd82170110cc0b343c2890866d449984bc9cd92b9a18371ff80a81bb99"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "FireRedASR V2 model files are missing. Download or import them in settings.",
        "缺少 FireRedASR V2 模型文件，请稍后在设置中配置或下载。",
        "缺少 FireRedASR V2 模型檔案，請稍後在設定中配置或下載。",
        "FireRedASR V2 モデルファイルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "ملفات نموذج FireRedASR V2 مفقودة. نزّلها أو استوردها من الإعدادات."
      )
    },
    configSchema: [
      {
        key: "numThreads",
        type: "slider",
        role: "runtime_option",
        defaultValue: 2,
        min: 1,
        max: 8,
        step: 1,
        label: l(
          "Threads (1-8)",
          "线程数（1-8）",
          "執行緒數（1-8）",
          "スレッド数（1-8）",
          "عدد الخيوط (1-8)"
        )
      },
      {
        key: "preloadEnabled",
        type: "switch",
        role: "runtime_option",
        defaultValue: true,
        label: l(
          "Aggressive model loading",
          "积极加载模型",
          "積極載入模型",
          "モデルを積極的に読み込む",
          "تحميل النموذج بقوة"
        )
      },
      {
        key: "useItn",
        type: "switch",
        role: "runtime_option",
        defaultValue: true,
        label: l(
          "Enable ITN (smart number recognition)",
          "启用 ITN（数字智能识别）",
          "啟用 ITN（數字智慧識別）",
          "ITN を有効にする（数字のスマート認識）",
          "تفعيل ITN (تعرّف ذكي على الأرقام)"
        )
      },
      {
        key: "pseudoStream",
        type: "switch",
        role: "runtime_option",
        defaultValue: false,
        label: l(
          "Enable pseudo streaming preview (fixed-length segments)",
          "启用伪流式预览（固定时长分句）",
          "啟用偽流式預覽（固定時長分句）",
          "疑似ストリーミングプレビューを有効化（固定長分割）",
          "تفعيل معاينة شبه البث (مقاطع بطول ثابت)"
        )
      },
      {
        key: "keepAliveMinutes",
        type: "select",
        role: "runtime_option",
        defaultValue: "-1",
        options: KEEP_ALIVE_OPTIONS,
        label: l(
          "Model unload policy",
          "模型卸载策略",
          "模型卸載策略",
          "モデルのアンロード方針",
          "سياسة إلغاء تحميل النموذج"
        )
      }
    ]
  },
  postProcessText(text) {
    if (!text || text.trim().length === 0) return "";
    return text.split("<sil>").join("").replace(/\s{2,}/g, " ").trim();
  }
};
var index_default = plugin;
export {
  index_default as default
};
