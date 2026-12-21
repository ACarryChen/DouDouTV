plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// 播放舱：播放会话控制、引擎工厂、磁盘缓存数据源、投屏与片头片尾策略。
// 两端播放器 Activity 壳与 Compose 界面留在 :app，只通过公开 API 调用这里。
android {
    namespace = "com.chen.doudoutv.player"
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
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(project(":fongmi"))

    // media3 只编译期可见：运行期由 :app 声明的 FongMi 私改 aar 提供
    compileOnly(fileTree(mapOf("dir" to "../fongmi/libs", "include" to listOf("jars/lib-*.jar"))))

    implementation("com.google.guava:guava:33.4.0-android")
    implementation("androidx.annotation:annotation:1.8.2")
    implementation("androidx.annotation:annotation-experimental:1.5.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
}
