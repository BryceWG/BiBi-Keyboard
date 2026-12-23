// plugins/parakeet/index.ts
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
    id: "parakeet",
    runtime: "local_sherpa",
    name: l(
      "Parakeet",
      "Parakeet",
      "Parakeet",
      "Parakeet",
      "Parakeet"
    ),
    description: l(
      "Offline Parakeet 0.6B transducer speech recognition (English / European).",
      "基于 Parakeet 0.6B transducer 的离线语音识别（英语 / 欧洲语言）。",
      "基於 Parakeet 0.6B transducer 的離線語音辨識（英語 / 歐洲語言）。",
      "Parakeet 0.6B transducer によるオフライン音声認識（英語・欧州言語）。",
      "تعرّف على الكلام دون اتصال عبر Parakeet 0.6B transducer (الإنجليزية / اللغات الأوروبية)."
    ),
    author: "BiBi-Keyboard",
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["local"],
    capabilities: ["batch", "local", "backup_candidate"],
    allowedDomains: [],
    localSherpa: {
      family: "offline_transducer",
      familyConfigClass: "com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig",
      modelConfigProperty: ["transducer", "transducerModel"],
      storageRoot: "parakeet",
      variantConfigKey: "variant",
      supportsPseudoStreaming: false,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled"
      },
      variantAliases: {
        "v2-int8": "0.6b-v2-int8",
        v2: "0.6b-v2-int8"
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
          id: "0.6b-v3-int8",
          label: l(
            "0.6B V3 INT8 (European) · ~640 MB",
            "0.6B V3 INT8（欧洲语言，约 640 MB）",
            "0.6B V3 INT8（歐洲語言，約 640 MB）",
            "0.6B V3 INT8（欧州言語・約 640 MB）",
            "0.6B V3 INT8 (أوروبي، حوالي 640 MB)"
          ),
          subDir: "0.6b-v3-int8",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.zip",
          estimatedSizeMb: 640,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 93939,
              sha256: "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 652184281,
              sha256: "acfc2b4456377e15d04f0243af540b7fe7c992f8d898d751cf134c3a55fd2247"
            },
            {
              slot: "decoder",
              fileName: "decoder.int8.onnx",
              sizeBytes: 11845275,
              sha256: "179e50c43d1a9de79c8a24149a2f9bac6eb5981823f2a2ed88d655b24248db4e"
            },
            {
              slot: "joiner",
              fileName: "joiner.int8.onnx",
              sizeBytes: 6355277,
              sha256: "3164c13fc2821009440d20fcb5fdc78bff28b4db2f8d0f0b329101719c0948b3"
            }
          ]
        },
        {
          id: "0.6b-v2-int8",
          label: l(
            "0.6B V2 INT8 (English) · ~631 MB",
            "0.6B V2 INT8（英语，约 631 MB）",
            "0.6B V2 INT8（英語，約 631 MB）",
            "0.6B V2 INT8（英語・約 631 MB）",
            "0.6B V2 INT8 (إنجليزي، حوالي 631 MB)"
          ),
          subDir: "0.6b-v2-int8",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.zip",
          estimatedSizeMb: 631,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 9384,
              sha256: "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 652184296,
              sha256: "a32b12d17bbbc309d0686fbbcc2987b5e9b8333a7da83fa6b089f0a2acd651ab"
            },
            {
              slot: "decoder",
              fileName: "decoder.int8.onnx",
              sizeBytes: 7257753,
              sha256: "b6bb64963457237b900e496ee9994b59294526439fbcc1fecf705b31a15c6b4e"
            },
            {
              slot: "joiner",
              fileName: "joiner.int8.onnx",
              sizeBytes: 1739080,
              sha256: "7946164367946e7f9f29a122407c3252b680dbae9a51343eb2488d057c3c43d2"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "Parakeet model files are missing. Download or import them in settings.",
        "缺少 Parakeet 模型文件，请在设置中配置或下载。",
        "缺少 Parakeet 模型檔案，請在設定中配置或下載。",
        "Parakeet モデルファイルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "ملفات نموذج Parakeet مفقودة. نزّلها أو استوردها من الإعدادات."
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
