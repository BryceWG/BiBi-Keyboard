// plugins/sensevoice/index.ts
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
    id: "sensevoice",
    runtime: "local_sherpa",
    name: l(
      "SenseVoice",
      "SenseVoice",
      "SenseVoice",
      "SenseVoice",
      "SenseVoice"
    ),
    description: l(
      "Offline multilingual speech recognition powered by SenseVoice, with pseudo-streaming preview.",
      "基于 SenseVoice 的离线多语种语音识别，支持伪流式预览。",
      "基於 SenseVoice 的離線多語種語音辨識，支援偽流式預覽。",
      "SenseVoice によるオフライン多言語音声認識（疑似ストリーミングプレビュー対応）。",
      "تعرّف على الكلام متعدد اللغات دون اتصال عبر SenseVoice، مع معاينة شبه البث."
    ),
    author: "BiBi-Keyboard",
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["local", "pseudo_streaming"],
    capabilities: ["batch", "local", "pseudo_streaming", "backup_candidate"],
    allowedDomains: [],
    localSherpa: {
      family: "offline_sense_voice",
      familyConfigClass: "com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig",
      modelConfigProperty: ["senseVoice", "sense_voice"],
      storageRoot: "sensevoice",
      variantConfigKey: "variant",
      supportsPseudoStreaming: true,
      supportsZipImport: true,
      runtimeConfigKeys: {
        numThreads: "numThreads",
        keepAliveMinutes: "keepAliveMinutes",
        preloadEnabled: "preloadEnabled",
        pseudoStream: "pseudoStream"
      },
      bindings: [
        {
          target: "family",
          fields: ["model"],
          source: { kind: "file", slot: "model" }
        },
        {
          target: "family",
          fields: ["language"],
          source: { kind: "config", key: "language" }
        },
        {
          target: "family",
          fields: ["useInverseTextNormalization", "useItn", "use_itn"],
          source: { kind: "config", key: "useItn" },
          cast: "boolean"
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
          id: "small-int8",
          label: l(
            "Small (INT8) · ~229 MB",
            "Small 量化版（INT8，约 229 MB）",
            "Small 量化版（INT8，約 229 MB）",
            "Small（INT8・約 229 MB）",
            "صغير (INT8، حوالي 229 MB)"
          ),
          subDir: "small-int8",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.zip",
          estimatedSizeMb: 229,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 315894,
              sha256: "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
            },
            {
              slot: "model",
              fileName: "model.int8.onnx",
              sizeBytes: 239233841,
              sha256: "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
            }
          ]
        },
        {
          id: "small-full",
          label: l(
            "Small (FP32) · ~895 MB",
            "Small 完整版（FP32，约 895 MB）",
            "Small 完整版（FP32，約 895 MB）",
            "Small（FP32・約 895 MB）",
            "صغير (FP32، حوالي 895 MB)"
          ),
          subDir: "small-full",
          legacySubDirs: ["."],
          downloadUrl: "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17.zip",
          estimatedSizeMb: 895,
          files: [
            {
              slot: "tokens",
              fileName: "tokens.txt",
              sizeBytes: 315894,
              sha256: "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
            },
            {
              slot: "model",
              fileName: "model.onnx",
              sizeBytes: 937617178,
              sha256: "977016bd9c79f9eb343430b5cc305e07ab64d5212dff41b0dcfa1694bee9a8cb"
            }
          ]
        }
      ],
      missingModelMessage: l(
        "SenseVoice model is missing. Download or import it in settings.",
        "缺少 SenseVoice 模型文件，请稍后在设置中配置或下载。",
        "缺少 SenseVoice 模型檔案，請稍後在設定中配置或下載。",
        "SenseVoice モデルが見つかりません。設定でダウンロードまたはインポートしてください。",
        "نموذج SenseVoice مفقود. نزّله أو استورده من الإعدادات."
      )
    },
    configSchema: [
      {
        key: "language",
        type: "select",
        role: "language",
        defaultValue: "auto",
        options: [
          {
            value: "auto",
            label: l("Auto", "自动", "自動", "自動", "تلقائي")
          },
          {
            value: "zh",
            label: l(
              "Chinese (zh)",
              "中文 (zh)",
              "中文 (zh)",
              "中国語 (zh)",
              "الصينية (zh)"
            )
          },
          {
            value: "en",
            label: l(
              "English (en)",
              "英语 (en)",
              "英語 (en)",
              "英語 (en)",
              "الإنجليزية (en)"
            )
          },
          {
            value: "ja",
            label: l(
              "Japanese (ja)",
              "日语 (ja)",
              "日語 (ja)",
              "日本語 (ja)",
              "اليابانية (ja)"
            )
          },
          {
            value: "ko",
            label: l(
              "Korean (ko)",
              "韩语 (ko)",
              "韓語 (ko)",
              "韓国語 (ko)",
              "الكورية (ko)"
            )
          },
          {
            value: "yue",
            label: l(
              "Cantonese (yue)",
              "粤语 (yue)",
              "粵語 (yue)",
              "広東語 (yue)",
              "الكانتونية (yue)"
            )
          }
        ],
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
  }
};
var index_default = plugin;
export {
  index_default as default
};
