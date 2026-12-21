plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// 数据舱：Room、来源/媒体仓储、Emby/TVBox/TMDB 客户端与来源配对服务。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.chen.doudoutv.data"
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
    // 直播仓储复用 FongMi 的 LiveApi/LiveParser 与 bean
    implementation(project(":fongmi"))

    // media3 只编译期可见：运行期由 :app 声明的 FongMi 私改 aar 提供
    compileOnly(fileTree(mapOf("dir" to "../fongmi/libs", "include" to listOf(
        "jars/lib-common.jar", "jars/lib-datasource.jar"
    ))))

    // AppDatabase 是公开类型，消费者需要 RoomDatabase 超类
    api("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    implementation("com.google.guava:guava:33.4.0-android")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("com.github.stuxuhai:jpinyin:1.1.8")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
