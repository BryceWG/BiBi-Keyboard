plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0"
}

val packagedAbiFilters = (findProperty("abiFilters") as String?)
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.takeIf { it.isNotEmpty() }
    ?: listOf("arm64-v8a")

configurations.matching { it.name == "composeMappingProducerClasspath" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name == "compose-group-mapping") {
            useVersion("2.5.0")
            because("AGP 9.5.3 requests 2.2.10, while the project uses Kotlin 2.5.0.")
        }
    }
}

configurations.configureEach {
    resolutionStrategy.force("androidx.compose.material3:material3-window-size-class:1.5.0")
}

// Local JVM unit tests run on the host and need the desktop QuickJS native library.
// Keep the Android AAR on compile classpaths, and swap in the same-version JVM artifact
// only when resolving unit-test runtime classpaths so there are no duplicate classes.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("io.github.dokar3:quickjs-kt-android"))
            .using(module("io.github.dokar3:quickjs-kt-jvm:1.1.4"))
            .because("JVM unit tests load the host QuickJS native library")
    }
}

android {
    namespace = "com.brycewg.asrkb"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.brycewg.asrkb"
        minSdk = 26
        targetSdk = 36
        versionCode = 185
        versionName = "5.0.0-beta.1"

        // 默认仅构建 arm64-v8a 以减小包体体积；CI 可通过 -PabiFilters=armeabi-v7a 单独出包。
        ndk {
            abiFilters += packagedAbiFilters
        }

        // 从环境变量注入免费服务内置 API Key（GitHub Secrets）
        buildConfigField(
            "String",
            "SF_FREE_API_KEY",
            "\"${System.getenv("SF_FREE_API_KEY") ?: ""}\""
        )

        // 从环境变量注入 PocketBase 地址
        val pbBaseUrl = System.getenv("POCKETBASE_BASE_URL") ?: ""
        resValue("string", "pocketbase_base_url", pbBaseUrl)
    }

    // 桌面/启动页图标资源单独一个 res root：drawable 为各造型前景，mipmap-anydpi-v26 为自适应图标组合，
    // 均由 scripts/generate_app_icons.py 生成，资源名与 res/drawable 等合并后全局唯一。
    sourceSets["main"].res.srcDir("src/main/res-app-icons")

    signingConfigs {
        create("release") {
            // 从环境变量读取签名配置
            storeFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            // 统一开启代码压缩和资源收缩
            isMinifyEnabled = true
            isShrinkResources = true

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            signingConfig = signingConfigs.findByName("release")?.takeIf {
                it.storeFile?.exists() == true
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        aidl = true
        viewBinding = true
        buildConfig = true
        compose = true
        resValues = true
    }

    // 安装包不分语言 split，便于手动切换
    bundle {
        language {
            enableSplit = false
        }
    }
    packaging {
        jniLibs {
            // Compress native libraries to reduce the standalone APK download size.
            useLegacyPackaging = true
            excludes += listOf(
                "**/libonnxruntime4j_jni.so",
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so"
            )
        }
        resources {
            excludes += listOf(
                "META-INF/services/lombok.*",
                "META-INF/INDEX.LIST",
                "README.md",
                "META-INF/README.md"
            )
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // JDK 17+ 封装了 java.base 内部包。Robolectric 4.17 初始化沙箱时要改 FileDescriptor，
            // 缺这些 --add-opens 会在进测试方法前抛 IllegalAccessException。
            all {
                it.jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED",
                    "--add-opens=java.base/java.security=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                    "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED"
                )
            }
        }
    }
}

// Kotlin 编译配置，使用 JDK 21 工具链，目标 JVM 21
kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

// Java 任务使用 JDK 21 编译，但源码/目标版本维持 17
val toolchainService = extensions.getByType(JavaToolchainService::class.java)
tasks.withType(JavaCompile::class.java).configureEach {
    javaCompiler.set(
        toolchainService.compilerFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    )
}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-nav-android:0.9.5-rc06")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    implementation("io.github.dokar3:quickjs-kt-android:1.1.4")

    // 远程 ASR 服务端（Ktor CIO + WebSocket）
    implementation("io.ktor:ktor-server-core:3.6.3")
    implementation("io.ktor:ktor-server-cio:3.6.3")
    implementation("io.ktor:ktor-server-websockets:3.6.3")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.5.0")

    // Porter API 统一接入 Porter/Shizuku；libsu 提供直接 Root 的独立守护进程。
    implementation("com.github.d4rken-org.porter-api:sdk-extras:0.9.0")
    implementation("com.github.d4rken-org.porter-api:shizuku-compat:0.9.0")
    implementation("com.github.topjohnwu.libsu:service:6.0.0")

    // AAR 占位：sherpa-onnx Kotlin API AAR 放在 app/libs/ 会自动识别
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar", "*.aar"))))
}
