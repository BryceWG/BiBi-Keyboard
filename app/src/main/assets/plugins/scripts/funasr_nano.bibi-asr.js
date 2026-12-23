// plugins/funasr_nano/index.ts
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
    id: "funasr_nano",
    runtime: "local_sherpa",
    name: l(
      "FunASR Nano",
      "FunASR Nano",
      "FunASR Nano",
      "FunASR Nano",
      "FunASR Nano"
    ),
    description: l(
      "Offline FunASR Nano speech recognition, including the multilingual MLT variant.",
      "基于 FunASR Nano 的离线语音识别，包含多语种 MLT 版本。",
      "基於 FunASR Nano 的離線語音辨識，包含多語種 MLT 版本。",
      "FunASR Nano によるオフライン音声認識（多言語 MLT 版を含む）。",
      "تعرّف على الكلام دون اتصال عبر FunASR Nano، بما في ذلك إصدار MLT متعدد اللغات."
    ),
    author: "BiBi-Keyboard",
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["local"],
    capabilities: ["batch", "local", "backup_candidate", "hotwords"],
    allowedDomains: [],
    localSherpa: {
      family: "offline_funasr_nano",
      familyConfigClass: "com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig",
      modelConfigProperty: ["funasrNano", "funasr_nano"],
      storageRoot: "funasr_nano",
      variantConfigKey: "variant",
      legacyCleanupPaths: ["sensevoice/nano-int8", "sensevoice/nano-full"],
      supportsPseudoStreaming: false,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled"
      },
      variantAliases: {
        "nano-full": "nano-int8",
        "mlt-nano-int8": "mlt-int8",
        "funasr-mlt-nano-int8": "mlt-int8"
      },
      bindings: [
        {
          target: "family",
          fields: ["encoderAdaptor"],
          source: { kind: "file", slot: "encoderAdaptor" }
        },
        {
          target: "family",
          fields: ["llm"],
          source: { kind: "file", slot: "llm" }
        },
        {
          target: "family",
          fields: ["embedding"],
          source: { kind: "file", slot: "embedding" }
        },
        {
          target: "family",
          fields: ["tokenizer"],
          source: { kind: "dir", slot: "tokenizer" }
        },
        {
          target: "family",
          fields: ["userPrompt"],
          source: { kind: "config", key: "userPrompt" }
        },
        {
          target: "family",
          fields: ["language"],
          source: { kind: "config", key: "language" }
        },
        {
          target: "family",
          fields: ["itn"],
          source: { kind: "config", key: "useItn" },
          cast: "boolean"
        },
        {
          target: "family",
          fields: ["hotwords"],
          source: { kind: "hotwords" },
          omitIfBlank: true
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
          id: "nano-int8",
          label: l(
            "Nano (INT8) · ~959 MB",
            "Nano（INT8，约 959 MB）",
            "Nano（INT8，約 959 MB）",
            "Nano（INT8・約 959 MB）",
            "Nano (INT8، حوالي 959 MB)"
          ),
          subDir: "nano-int8",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-funasr-nano-int8-2025-12-30.zip",
          estimatedSizeMb: 959,
          files: [
            {
              slot: "embedding",
              fileName: "embedding.int8.onnx",
              sizeBytes: 155584380,
              sha256: "95e61cd0c9c3b9543339a4cf973c95c116815e745ccc1e0285cbd81f76d18644"
            },
            {
              slot: "encoderAdaptor",
              fileName: "encoder_adaptor.int8.onnx",
              sizeBytes: 237792748,
              sha256: "f36dea2e30fbc33b5db1d7a7265cc976c5e5586c77b042d5adb1ad27c72db422"
            },
            {
              slot: "llm",
              fileName: "llm.int8.onnx",
              sizeBytes: 600356593,
              sha256: "dfbf9aa3be41bccc257587f151e15c63fbe1b549f2b517f5ccd5bdce3bf4322a"
            },
            {
              slot: "tokenizer",
              fileName: "tokenizer.json",
              sizeBytes: 11422654,
              sha256: "aeb13307a71acd8fe81861d94ad54ab689df773318809eed3cbe794b4492dae4"
            }
          ]
        },
        {
          id: "mlt-int8",
          label: l(
            "MLT Nano (multilingual, INT8) · ~959 MB",
            "MLT Nano（多语种，INT8，约 959 MB）",
            "MLT Nano（多語種，INT8，約 959 MB）",
            "MLT Nano（多言語・INT8・約 959 MB）",
            "MLT Nano (متعدد اللغات، INT8، حوالي 959 MB)"
          ),
          subDir: "mlt-int8",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-funasr-mlt-nano-int8-2026-03-21.zip",
          estimatedSizeMb: 959,
          files: [
            {
              slot: "embedding",
              fileName: "embedding.int8.onnx",
              sizeBytes: 155583106,
              sha256: "2eb6f47e9119b0e92cb38caea8d41505d446c7ee829a44f91619498a6ec7594b"
            },
            {
              slot: "encoderAdaptor",
              fileName: "encoder_adaptor.int8.onnx",
              sizeBytes: 237792749,
              sha256: "0ccd6c75ffe07d724921fd0787389479c3ae8d84e60f55508f43d87c0f02bc85"
            },
            {
              slot: "llm",
              fileName: "llm.int8.onnx",
              sizeBytes: 600356593,
              sha256: "2e54f5d0e7a7147df785a8318d8680a582678f95fb3dfbb5b9aa2d4e55e6ff6c"
            },
            {
              slot: "tokenizer",
              fileName: "tokenizer.json",
              sizeBytes: 11422654,
              sha256: "aeb13307a71acd8fe81861d94ad54ab689df773318809eed3cbe794b4492dae4"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "FunASR Nano model is missing. Download or import it in settings.",
        "缺少 FunASR Nano 模型文件，请稍后在设置中配置或下载。",
        "缺少 FunASR Nano 模型檔案，請稍後在設定中配置或下載。",
        "FunASR Nano モデルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "نموذج FunASR Nano مفقود. نزّله أو استورده من الإعدادات."
      )
    },
    configSchema: [
      {
        key: "language",
        type: "text",
        role: "language",
        defaultValue: "",
        placeholder: l(
          "Auto / unspecified, e.g. 中文 or 英文",
          "自动 / 不指定，例如 中文 或 英文",
          "自動 / 不指定，例如 中文 或 英文",
          "自動 / 未指定（例：中文、英文）",
          "تلقائي / غير محدد، مثال: 中文 أو 英文"
        ),
        label: l(
          "Recognition language",
          "识别语言",
          "識別語言",
          "認識言語",
          "لغة التعرّف"
        )
      },
      {
        key: "numThreads",
        type: "slider",
        role: "runtime_option",
        defaultValue: 4,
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
          "ITN を有効にする（数字のスマート認識）",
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
      },
      {
        key: "userPrompt",
        type: "text",
        role: "prompt",
        defaultValue: "语音转写：",
        multiline: true,
        label: l(
          "User prompt",
          "User Prompt（提示词）",
          "User Prompt（提示詞）",
          "ユーザープロンプト",
          "موجّه المستخدم"
        ),
        description: l(
          "Long prompts may slow down processing.",
          "较长的 Prompt 可能会拖慢处理速度。",
          "較長的 Prompt 可能會拖慢處理速度。",
          "長いプロンプトは処理が遅くなる可能性があります。",
          "الموجّهات الطويلة قد تبطئ المعالجة."
        )
      }
    ]
  }
};
var index_default = plugin;
export {
  index_default as default
};
