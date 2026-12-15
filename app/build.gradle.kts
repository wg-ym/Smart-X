plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.example.smartlife"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.smartlife"
        minSdk = 29
        targetSdk = 37
        versionCode = 13
        versionName = "1.0"

        // 「检查更新」从这里读最新 Release。换仓库时只改这两行。
        buildConfigField("String", "UPDATE_OWNER", "\"wg-ym\"")
        buildConfigField("String", "UPDATE_REPO", "\"Smart-X\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        // 设置页「关于」要显示版本号，反射读 BuildConfig 需要这个开关；
        // 否则 Version 一栏只能显示「未知」。
        buildConfig = true
    }

    testOptions {
        unitTests {
            // 解析器里有 android.util.Log 调用。本地 JVM 单测没有 Android 运行时，
            // 未 mock 的 Log 会抛 "Method w in android.util.Log not mocked"，
            // 让本来纯逻辑的解析测试整片失败。返回默认值即可，日志本身不需要断言。
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    // 解析器用的是 org.json（JSONObject/JSONArray/JSONTokener）。本地 JVM 单测里
    // android.jar 提供的是桩实现，nextValue() 一律返回 null，一切解析都读不到内容，
    // 于是「用真实响应跑回归」根本跑不起来。引入 org.json 的真实实现来替换桩。
    testImplementation(libs.org.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}