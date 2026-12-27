// plugins/qwen3_asr/index.ts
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
    id: "qwen3_asr",
    runtime: "local_sherpa",
    name: l(
      "Qwen3-ASR",
      "Qwen3-ASR",
      "Qwen3-ASR",
      "Qwen3-ASR",
      "Qwen3-ASR"
    ),
    description: l(
      "Offline Qwen3-ASR 0.6B / 1.7B and fine-tuned Rumble 2 Flash speech recognition with rule-based ITN.",
      "基于 Qwen3-ASR 0.6B / 1.7B 及 Rumble 2 Flash 微调版的离线语音识别，支持规则 ITN。",
      "基於 Qwen3-ASR 0.6B / 1.7B 及 Rumble 2 Flash 微調版的離線語音辨識，支援規則 ITN。",
      "Qwen3-ASR 0.6B / 1.7B およびファインチューン版 Rumble 2 Flash によるオフライン音声認識（ルールベース ITN 対応）。",
      "تعرّف على الكلام دون اتصال عبر Qwen3-ASR 0.6B / 1.7B ونسخة Rumble 2 Flash المضبوطة مع ITN قائم على القواعد."
    ),
    releaseNotes: l(
      "Added the Rumble 2 Flash fine-tuned model and its INT8 quantized variant (~2.3 GB / 628 MB).",
      "新增 Rumble 2 Flash 微调模型及 INT8 量化版本（约 2.3 GB / 628 MB）。",
      "新增 Rumble 2 Flash 微調模型及 INT8 量化版本（約 2.3 GB / 628 MB）。",
      "Rumble 2 Flash ファインチューンモデルと INT8 量子化版（約 2.3 GB / 628 MB）を追加しました。",
      "إضافة نموذج Rumble 2 Flash المضبوط ونسخته الكمّية INT8 (حوالي 2.3 GB / 628 MB)."
    ),
    author: "BiBi-Keyboard",
    updateUrl: "https://brycewg.github.io/BiBi-Keyboard-Plugins/plugins/qwen3_asr.bibi-asr.js",
    version: "1.1.0",
    minApiVersion: 1,
    tags: ["local"],
    capabilities: ["batch", "local", "backup_candidate", "hotwords"],
    allowedDomains: [],
    localSherpa: {
      family: "offline_qwen3_asr",
      familyConfigClass: "com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig",
      modelConfigProperty: ["qwen3Asr", "qwen3_asr"],
      storageRoot: "qwen3_asr",
      variantConfigKey: "variant",
      supportsPseudoStreaming: false,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled"
      },
      variantAliases: {
        "qwen3-0.6b": "qwen3-0.6b-int8",
        "0.6b-int8": "qwen3-0.6b-int8",
        "0.6b": "qwen3-0.6b-int8",
        "qwen3-1.7b": "qwen3-1.7b-int8",
        "1.7b-int8": "qwen3-1.7b-int8",
        "1.7b": "qwen3-1.7b-int8"
      },
      finalizeText: {
        chineseItnConfigKey: "useItn"
      },
      bindings: [
        {
          target: "family",
          fields: ["convFrontend"],
          source: { kind: "file", slot: "convFrontend" }
        },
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
          fields: ["tokenizer"],
          source: { kind: "dir", slot: "tokenizerConfig" }
        },
        {
          target: "family",
          fields: ["maxTotalLen"],
          source: { kind: "const", value: 512 }
        },
        {
          target: "family",
          fields: ["maxNewTokens"],
          source: { kind: "const", value: 512 }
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
          id: "qwen3-0.6b-int8",
          label: l(
            "Qwen3-ASR 0.6B (INT8) · ~942 MB",
            "Qwen3-ASR 0.6B（INT8，约 942 MB）",
            "Qwen3-ASR 0.6B（INT8，約 942 MB）",
            "Qwen3-ASR 0.6B（INT8・約 942 MB）",
            "Qwen3-ASR 0.6B (INT8، حوالي 942 MB)"
          ),
          subDir: "qwen3-0.6b-int8",
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.zip",
          estimatedSizeMb: 942,
          files: [
            {
              slot: "convFrontend",
              fileName: "conv_frontend.onnx",
              sizeBytes: 44148281,
              sha256: "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 182491662,
              sha256: "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9"
            },
            {
              slot: "decoder",
              fileName: "decoder.int8.onnx",
              sizeBytes: 755914231,
              sha256: "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"
            },
            {
              slot: "merges",
              fileName: "merges.txt",
              sizeBytes: 1671853,
              sha256: "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"
            },
            {
              slot: "tokenizerConfig",
              fileName: "tokenizer_config.json",
              sizeBytes: 12487,
              sha256: "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c"
            },
            {
              slot: "vocab",
              fileName: "vocab.json",
              sizeBytes: 2776833,
              sha256: "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"
            }
          ]
        },
        {
          id: "qwen3-1.7b-int8",
          label: l(
            "Qwen3-ASR 1.7B (INT8) · ~2.2 GB",
            "Qwen3-ASR 1.7B（INT8，约 2.2 GB）",
            "Qwen3-ASR 1.7B（INT8，約 2.2 GB）",
            "Qwen3-ASR 1.7B（INT8・約 2.2 GB）",
            "Qwen3-ASR 1.7B (INT8، حوالي 2.2 GB)"
          ),
          subDir: "qwen3-1.7b-int8",
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-qwen3-asr-1.7B-int8-2026-08-04.zip",
          estimatedSizeMb: 2293,
          files: [
            {
              slot: "convFrontend",
              fileName: "conv_frontend.onnx",
              sizeBytes: 48080441,
              sha256: "3cb27a9fe94d95c938e476f2012b21aba2ec0bfceef33b0e58acd208946bafdd"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 314222162,
              sha256: "a5deedae034ece715de8ed204378d8c77f889af3a60c2566581135e84cced7cd"
            },
            {
              slot: "decoder",
              fileName: "decoder.int8.onnx",
              sizeBytes: 2037091087,
              sha256: "41eafdf582b124c5fb050a59ca3331a6ec62db0d5ce35d456e9f999f7e6ad042"
            },
            {
              slot: "merges",
              fileName: "merges.txt",
              sizeBytes: 1671853,
              sha256: "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"
            },
            {
              slot: "tokenizerConfig",
              fileName: "tokenizer_config.json",
              sizeBytes: 12487,
              sha256: "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c"
            },
            {
              slot: "vocab",
              fileName: "vocab.json",
              sizeBytes: 2776833,
              sha256: "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"
            }
          ]
        },
        {
          id: "rumble-2-flash",
          label: l(
            "Qwen3-ASR Rumble 2 Flash (FP32) · ~2.3 GB",
            "Qwen3-ASR Rumble 2 Flash 微调版（FP32，约 2.3 GB）",
            "Qwen3-ASR Rumble 2 Flash 微調版（FP32，約 2.3 GB）",
            "Qwen3-ASR Rumble 2 Flash ファインチューン版（FP32・約 2.3 GB）",
            "Qwen3-ASR Rumble 2 Flash (نسخة مضبوطة، FP32، حوالي 2.3 GB)"
          ),
          subDir: "rumble-2-flash",
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-rumble-2-flash-2026-12-04.zip",
          estimatedSizeMb: 2341,
          files: [
            {
              slot: "convFrontend",
              fileName: "conv_frontend.onnx",
              sizeBytes: 44147300,
              sha256: "4d705c520fc7cd77faed8443ca62adb342378b64582d342a89d60a8b9567b0cd"
            },
            {
              slot: "encoder",
              fileName: "encoder.onnx",
              sizeBytes: 701623669,
              sha256: "2b13f9deda3c3b2198003b994f02575a704b2eb58e90f51eda651388d2322f10"
            },
            {
              slot: "decoder",
              fileName: "decoder.onnx",
              sizeBytes: 1697484895,
              sha256: "894acbaabdb686a4908a0ac6210146ea8ee358946085ea42ffccc6d195925185"
            },
            {
              slot: "merges",
              fileName: "merges.txt",
              sizeBytes: 1075910,
              sha256: "ca57770275b525f8766ed68bf4b2d1d66b85adc41b06d8b5686cc3ca2b808aa9"
            },
            {
              slot: "tokenizerConfig",
              fileName: "tokenizer_config.json",
              sizeBytes: 13640,
              sha256: "aff598d797fad6076b5cae243cdec760d3502f20aa5754f3c7f55ae4877fc5cb"
            },
            {
              slot: "vocab",
              fileName: "vocab.json",
              sizeBytes: 1961918,
              sha256: "c5e356c0638515539c196bca5da724fcf35a91fceaf1a2204c2a7193adc21059"
            }
          ]
        },
        {
          id: "rumble-2-flash-int8",
          label: l(
            "Qwen3-ASR Rumble 2 Flash (INT8) · ~628 MB",
            "Qwen3-ASR Rumble 2 Flash 微调版（INT8，约 628 MB）",
            "Qwen3-ASR Rumble 2 Flash 微調版（INT8，約 628 MB）",
            "Qwen3-ASR Rumble 2 Flash ファインチューン版（INT8・約 628 MB）",
            "Qwen3-ASR Rumble 2 Flash (نسخة مضبوطة، INT8، حوالي 628 MB)"
          ),
          subDir: "rumble-2-flash-int8",
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-rumble-2-flash-int8-2026-12-04.zip",
          estimatedSizeMb: 628,
          files: [
            {
              slot: "convFrontend",
              fileName: "conv_frontend.onnx",
              sizeBytes: 44147300,
              sha256: "4d705c520fc7cd77faed8443ca62adb342378b64582d342a89d60a8b9567b0cd"
            },
            {
              slot: "encoder",
              fileName: "encoder.int8.onnx",
              sizeBytes: 177181270,
              sha256: "929b6873de1261ef9fa50a8c875fd0af44bb095d042ecb67c7d1db93c3254cae"
            },
            {
              slot: "decoder",
              fileName: "decoder.int8.onnx",
              sizeBytes: 426401381,
              sha256: "cce835bdd140e68fb1e7fdae13b54f39137c835545176418e9798cc60d7d1caa"
            },
            {
              slot: "merges",
              fileName: "merges.txt",
              sizeBytes: 1075910,
              sha256: "ca57770275b525f8766ed68bf4b2d1d66b85adc41b06d8b5686cc3ca2b808aa9"
            },
            {
              slot: "tokenizerConfig",
              fileName: "tokenizer_config.json",
              sizeBytes: 13640,
              sha256: "aff598d797fad6076b5cae243cdec760d3502f20aa5754f3c7f55ae4877fc5cb"
            },
            {
              slot: "vocab",
              fileName: "vocab.json",
              sizeBytes: 1961918,
              sha256: "c5e356c0638515539c196bca5da724fcf35a91fceaf1a2204c2a7193adc21059"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "Qwen3-ASR model files are missing. Download or import them in settings.",
        "缺少 Qwen3-ASR 模型文件，请在设置中配置或下载。",
        "缺少 Qwen3-ASR 模型檔案，請在設定中配置或下載。",
        "Qwen3-ASR モデルファイルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "ملفات نموذج Qwen3-ASR مفقودة. نزّلها أو استوردها من الإعدادات."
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
    let out = text.trim().replace(/^[\u200B\uFEFF]+/, "");
    const marker = "<asr_text>";
    const markerIndex = out.indexOf(marker);
    if (markerIndex >= 0) {
      const prefix = out.slice(0, markerIndex).trim();
      if (prefix.length === 0 || prefix.toLowerCase().startsWith("language ")) {
        out = out.slice(markerIndex + marker.length);
      }
      out = out.split(marker).join("");
    }
    return out.replace(/<\|im_end\|>/g, "").replace(/<\|im_start\|>/g, "").trim();
  }
};
var index_default = plugin;
export {
  index_default as default
};
