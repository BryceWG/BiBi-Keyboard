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
      "Offline Russian GigaAM v3 speech recognition with punctuation.",
      "基于 GigaAM v3 的离线俄语语音识别（含标点）。",
      "基於 GigaAM v3 的離線俄語語音辨識（含標點）。",
      "GigaAM v3 によるオフライン ロシア語音声認識（句読点付き）。",
      "تعرّف على الكلام الروسي دون اتصال عبر GigaAM v3 مع الترقيم."
    ),
    author: "BiBi-Keyboard",
    version: "1.0.0",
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
        }
      ],
      missingModelMessage: l(
        "GigaAM v3 Russian model files are missing. Download or import them in settings.",
        "缺少 GigaAM v3 俄语模型文件，请在设置中下载或导入。",
        "缺少 GigaAM v3 俄語模型檔案，請在設定中下載或匯入。",
        "GigaAM v3 ロシア語モデルファイルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "ملفات نموذج GigaAM v3 الروسي مفقودة. نزّلها أو استوردها من الإعدادات."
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
