// plugins/x_asr/index.ts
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
    id: "x_asr",
    runtime: "local_sherpa",
    legacyIds: ["x-asr", "paraformer"],
    name: l(
      "X-ASR",
      "X-ASR",
      "X-ASR",
      "X-ASR",
      "X-ASR"
    ),
    description: l(
      "Offline Chinese / English X-ASR streaming speech recognition with real-time preview.",
      "基于 X-ASR 的中英双语离线流式语音识别，支持实时预览。",
      "基於 X-ASR 的中英雙語離線串流語音辨識，支援即時預覽。",
      "X-ASR による中国語・英語オフラインストリーミング音声認識（リアルタイムプレビュー対応）。",
      "تعرّف على الكلام الصيني / الإنجليزي دون اتصال عبر X-ASR مع معاينة فورية."
    ),
    releaseNotes: l(
      "Added a lighter X-ASR INT8 quantized model (~162 MB) with significantly lower storage usage.",
      "新增 X-ASR INT8 量化模型版本（约 162 MB），大幅减少存储占用。",
      "新增 X-ASR INT8 量化模型版本（約 162 MB），大幅減少儲存空間佔用。",
      "より軽量な X-ASR INT8 量子化モデル（約 162 MB）を追加し、ストレージ使用量を大幅に削減しました。",
      "إضافة نسخة X-ASR INT8 الكمّية الأخف وزناً (حوالي 162 MB) لتقليل مساحة التخزين بشكل ملحوظ."
    ),
    author: "BiBi-Keyboard",
    updateUrl: "https://brycewg.github.io/BiBi-Keyboard-Plugins/plugins/x_asr.bibi-asr.js",
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["local", "recommended", "streaming", "accurate"],
    capabilities: ["streaming", "local", "backup_candidate"],
    allowedDomains: [],
    localSherpa: {
      engine: "x_asr_streaming",
      family: "online_x_asr",
      storageRoot: "x_asr",
      variantConfigKey: "variant",
      supportsPseudoStreaming: false,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled"
      },
      variants: [
        {
          id: "x-asr-480ms",
          label: l(
            "Zh+En (480 ms) · Approx. 530MB · Recommended: 8GB+ RAM",
            "中英（480 ms）· 约 530MB · 建议 8GB+ 内存设备",
            "中英（480 ms）· 約 530MB · 建議 8GB+ 記憶體裝置",
            "中英（480 ms）· 約 530MB · メモリ8GB以上を推奨",
            "صيني+إنجليزي (480 مللي ثانية) · حوالي 530MB · يُنصح بذاكرة RAM بسعة 8GB أو أكثر"
          ),
          subDir: "x-asr-480ms",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-streaming-x-asr-480ms-zh-en.zip",
          estimatedSizeMb: 586,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 58806,
              sha256: "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"
            },
            {
              slot: "encoder",
              fileName: "encoder-480ms.onnx",
              sizeBytes: 592968361,
              sha256: "0c3454033d249081df124ddcd7adaf3deca07d0b999b26f2ee5d2475d37abc74"
            },
            {
              slot: "decoder",
              fileName: "decoder-480ms.onnx",
              sizeBytes: 11309084,
              sha256: "3658368d274a5d5fd39a7ac20c46bed0ad9cfea1f0feddef30d5d89797c1f499"
            },
            {
              slot: "joiner",
              fileName: "joiner-480ms.onnx",
              sizeBytes: 10260467,
              sha256: "03781c98165a2385024c9cecdd2b6b13310d81db23a62c7da420782c2915cf81"
            }
          ]
        },
        {
          id: "x-asr-480ms-int8",
          label: l(
            "Zh+En INT8 (480 ms) · Approx. 162MB · Recommended: 4GB+ RAM",
            "中英 INT8（480 ms）· 约 162MB · 建议 4GB+ 内存设备",
            "中英 INT8（480 ms）· 約 162MB · 建議 4GB+ 記憶體裝置",
            "中英 INT8（480 ms）· 約 162MB · メモリ4GB以上を推奨",
            "صيني+إنجليزي INT8 (480 مللي ثانية) · حوالي 162MB · يُنصح بذاكرة RAM بسعة 4GB أو أكثر"
          ),
          subDir: "x-asr-480ms-int8",
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05.zip",
          estimatedSizeMb: 162,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 58806,
              sha256: "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 155278641,
              sha256: "908596dcc137a73b95be908ca55e88caa1b3dbbe8027c171615f4b0609c5eb1e"
            },
            {
              slot: "decoder",
              fileName: "decoder.onnx",
              sizeBytes: 11309084,
              sha256: "a1cbc9eac2d5e3fb6617a218c67ad6daaa7f4e0fd225f08b2c22ab0413c8c257"
            },
            {
              slot: "joiner",
              fileName: "joiner.int8.onnx",
              sizeBytes: 2581422,
              sha256: "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "X-ASR model files are missing. Please configure or download in Settings",
        "缺少 X-ASR 模型文件，请稍后在设置中配置或下载",
        "缺少 X-ASR 模型檔案，請稍後在設定中配置或下載",
        "X-ASR モデルが見つかりません。設定で構成またはダウンロードしてください",
        "ملفات نموذج X-ASR مفقودة. اضبطها أو نزّلها من الإعدادات"
      )
    },
    recordedAudioReplay: {
      defaultMode: "replay_stream"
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
        key: "useItn",
        type: "switch",
        role: "runtime_option",
        defaultValue: true,
        label: l(
          "Enable ITN (smart number recognition)",
          "启用 ITN（数字智能识别）",
          "啟用 ITN（數字智慧識別）",
          "ITNを有効化（数字スマート認識）",
          "تفعيل ITN (تعرّف ذكي على الأرقام)"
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
          "積極的にモデルを読み込む",
          "تحميل النموذج بقوة"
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
          "モデルアンロード方針",
          "سياسة إلغاء تحميل النموذج"
        )
      }
    ]
  }
};
var index_default = plugin;
export {
  index_default as default
};
