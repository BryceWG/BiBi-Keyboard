// plugins/giga_am/index.ts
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
    id: "giga_am",
    runtime: "local_sherpa",
    name: l(
      "GigaAM",
      "GigaAM",
      "GigaAM",
      "GigaAM",
      "GigaAM"
    ),
    description: l(
      "Offline GigaAM speech recognition with punctuation: v3 Russian, and v4 Russian & English with capitalization.",
      "基于 GigaAM 的离线语音识别（含标点）：v3 俄语，以及 v4 俄语与英语（含大小写）。",
      "基於 GigaAM 的離線語音辨識（含標點）：v3 俄語，以及 v4 俄語與英語（含大小寫）。",
      "GigaAM によるオフライン音声認識（句読点付き）：v3 ロシア語、および v4 ロシア語・英語（大文字対応）。",
      "تعرّف على الكلام دون اتصال عبر GigaAM مع الترقيم: v3 للروسية، وv4 للروسية والإنجليزية مع الكتابة بالأحرف الكبيرة."
    ),
    releaseNotes: l(
      "Added the GigaAM v4 Russian & English model (~236 MB) with punctuation and capitalization support.",
      "新增 GigaAM v4 俄语与英语模型（约 236 MB），支持标点与大小写。",
      "新增 GigaAM v4 俄語與英語模型（約 236 MB），支援標點與大小寫。",
      "GigaAM v4 ロシア語・英語モデル（約 236 MB、句読点と大文字対応）を追加しました。",
      "إضافة نموذج GigaAM v4 للروسية والإنجليزية (حوالي 236 MB) مع دعم الترقيم والكتابة بالأحرف الكبيرة."
    ),
    author: "BiBi-Keyboard",
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["local", "russian"],
    capabilities: ["batch", "local", "backup_candidate"],
    allowedDomains: [],
    localSherpa: {
      family: "offline_transducer",
      familyConfigClass: "com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig",
      modelConfigProperty: ["transducer", "transducerModel"],
      storageRoot: "giga_am",
      variantConfigKey: "variant",
      supportsPseudoStreaming: false,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled"
      },
      bindings: [
        {
          target: "family",
          fields: ["encoder"],
          source: { kind: "file", slot: "encoder" }
        },
        {
          target: "family",
          fields: ["decoder"],
          source: { kind: "file", slot: "decoder" }
        },
        {
          target: "family",
          fields: ["joiner"],
          source: { kind: "file", slot: "joiner" }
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
        },
        {
          target: "model",
          fields: ["modelType", "model_type"],
          source: { kind: "const", value: "nemo_transducer" }
        }
      ],
      variants: [
        {
          id: "giga-v3",
          label: l(
            "GigaAM v3 Russian (punctuation) · ~222 MB",
            "GigaAM v3 俄语（含标点，约 222 MB）",
            "GigaAM v3 俄語（含標點，約 222 MB）",
            "GigaAM v3 ロシア語（句読点付き・約 222 MB）",
            "GigaAM v3 للروسية (مع الترقيم، حوالي 222 MB)"
          ),
          subDir: "giga-v3",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-nemo-transducer-punct-giga-am-v3-russian-2025-12-16.zip",
          estimatedSizeMb: 222,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 13354,
              sha256: "39abae20e692998290c574e606f11a9edef2902a1995463fcff63d1490cf22b7"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 224570820,
              sha256: "369f35a71bf288d3b8e0391fabd8dba5f2314088d440bca474056b7b4b6e66bf"
            },
            {
              slot: "decoder",
              fileName: "decoder.onnx",
              sizeBytes: 4600132,
              sha256: "38fc7475443ea2a26f63211ca350f73ac50fff824ab7a3876ee2bd610c53bbc4"
            },
            {
              slot: "joiner",
              fileName: "joiner.onnx",
              sizeBytes: 2712896,
              sha256: "602ff7017a93311aad34df1437c8d7f49911353c13d6eae7a6ee7b041339465c"
            }
          ]
        },
        {
          id: "giga-v4-ru-en",
          label: l(
            "GigaAM v4 Russian & English (punctuation) · ~236 MB",
            "GigaAM v4 俄语与英语（含标点，约 236 MB）",
            "GigaAM v4 俄語與英語（含標點，約 236 MB）",
            "GigaAM v4 ロシア語・英語（句読点付き・約 236 MB）",
            "GigaAM v4 للروسية والإنجليزية (مع الترقيم، حوالي 236 MB)"
          ),
          subDir: "giga-v4-ru-en",
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28.zip",
          estimatedSizeMb: 236,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 9982,
              sha256: "4af4f59269ff664ea6a55838b12fa0cb5e07bd5e019202b4d38b3fbc9275e923"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 240077125,
              sha256: "fb46dc31e87e4984dae9a2505dceb2cb9bf7b45dc12992dd09425dc0a773ce9d"
            },
            {
              slot: "decoder",
              fileName: "decoder.onnx",
              sizeBytes: 4600143,
              sha256: "af4b2b18119edd8886f7f1707e425fdf6d33b04fecee10694946c097b75073d2"
            },
            {
              slot: "joiner",
              fileName: "joiner.onnx",
              sizeBytes: 2712927,
              sha256: "5dd00da87105cefba92ee239a04d6e1fdb8b22c3e8240223aa435da732828aee"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "GigaAM model files are missing. Download or import them in settings.",
        "缺少 GigaAM 模型文件，请在设置中下载或导入。",
        "缺少 GigaAM 模型檔案，請在設定中下載或匯入。",
        "GigaAM モデルファイルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "ملفات نموذج GigaAM مفقودة. نزّلها أو استوردها من الإعدادات."
      )
    },
    configSchema: [
      {
        key: "numThreads",
        type: "slider",
        role: "runtime_option",
        defaultValue: 3,
        min: 1,
        max: 8,
        step: 1,
        label: l(
          "Threads (1-8)",
          "线程数（1-8）",
          "執行緒數（1-8）",
          "スレッド数（1-8）",
          "عدد مؤشرات الترابط (1-8)"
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
  }
};
var index_default = plugin;
export {
  index_default as default
};
