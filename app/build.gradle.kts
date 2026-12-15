import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.paparazzi)
}

// ---- Release 签名 ----
// keystore.properties 不入库（见 .gitignore）；CI 在构建前把 GitHub Secrets 写成同名文件。
// 这里只读配置，不写死任何密码。文件缺失或字段不全时退回 debug 签名并明确告警。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val releaseKeystoreFile = keystoreProperties.getProperty("storeFile")
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
val hasReleaseSigning = releaseKeystoreFile?.isFile == true &&
    !keystoreProperties.getProperty("storePassword").isNullOrBlank() &&
    !keystoreProperties.getProperty("keyAlias").isNullOrBlank() &&
    !keystoreProperties.getProperty("keyPassword").isNullOrBlank()

if (!hasReleaseSigning && gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }) {
    logger.lifecycle(
        "⚠️ 正在使用 debug 签名，不能用于分发（keystore.properties 缺失或字段不完整：${keystorePropertiesFile.absolutePath}）",
    )
}

/** Copies `skills/examples/<name>/...` into an asset folder `skills/<name>/...` of the APK. */
abstract class BundleSkillsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val examples: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun bundle() {
        fs.sync {
            from(examples)
            into(output.dir("skills"))
            exclude("**/.*")
        }
    }
}

val bundleSkills = tasks.register<BundleSkillsTask>("bundleSkillAssets") {
    examples.set(rootProject.layout.projectDirectory.dir("skills/examples"))
    output.set(layout.buildDirectory.dir("generated/skill-assets"))
}

android {
    namespace = "dev.lily.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.lily.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            // R8：压缩代码 + 混淆 + 资源裁剪。规则见 app/proguard-rules.pro。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // 有正式 keystore 就用正式签名；没有就退回 debug，只用于本地验证。
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // 存量问题放进基线，新增问题直接失败；改完存量后可以把对应条目从基线里删掉。
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
        // 这些检查在 Compose / 无障碍场景里误报多，先关掉。
        disable += setOf("UnusedResources", "GradleDependency")
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/previous-compilation-data.bin") }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundleSkills, BundleSkillsTask::output)
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core-api"))
    implementation(project(":core-llm"))
    implementation(project(":core-memory"))
    implementation(project(":core-skills"))
    implementation(project(":core-sentinel"))
    implementation(project(":core-agent"))
    implementation(project(":core-health"))
    implementation(project(":core-device"))
    implementation(project(":core-mcp"))
    implementation(project(":hands"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.health.connect)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    // 仅测试期：JVM 渲染 Compose 截图（不进入 APK、不引入运行时依赖）。
    testImplementation(libs.paparazzi)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
}
