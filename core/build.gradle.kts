plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// 基础能力舱：不依赖任何业务模块，只放设置、日志脱敏、结果类型与播放器磁盘缓存。
android {
    namespace = "com.chen.doudoutv.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // media3 只编译期可见：运行期由 :app 声明的 FongMi 私改 aar 提供
    compileOnly(fileTree(mapOf("dir" to "../fongmi/libs", "include" to listOf(
        "jars/lib-common.jar", "jars/lib-datasource.jar"
    ))))

    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")

    testImplementation("junit:junit:4.13.2")
}
