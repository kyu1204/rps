import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	alias(libs.plugins.android.application)
	alias(libs.plugins.kotlin.compose)
	alias(libs.plugins.kotlin.parcelize)
}

android {
	namespace = "app.rps"
	compileSdk = 37
	buildToolsVersion = "37.0.0"
	ndkVersion = "28.2.13676358"

	defaultConfig {
		applicationId = "app.rps"
		minSdk = 34 // Quest 3 / 3S run Horizon OS on Android 14
		targetSdk = 34
		versionCode = 2
		versionName = "0.1.1"
		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
		ndk { abiFilters += "arm64-v8a" }
		externalNativeBuild {
			cmake {
				// the streaming engine is chiaki-ng's libchiaki (../chiaki-ng), only the library: our JNI/XR code is in src/main/cpp
				arguments += listOf(
					"-DCHIAKI_ENABLE_TESTS=OFF",
					"-DCHIAKI_ENABLE_CLI=OFF",
					"-DCHIAKI_ENABLE_GUI=OFF",
					"-DCHIAKI_ENABLE_SETSU=OFF",
					"-DCHIAKI_ENABLE_ANDROID=OFF",
					"-DCHIAKI_ENABLE_FFMPEG_DECODER=OFF",
					"-DCHIAKI_ENABLE_PI_DECODER=OFF",
					"-DCHIAKI_LIB_ENABLE_OPUS=OFF",
					"-DCHIAKI_LIB_OPENSSL_EXTERNAL_PROJECT=ON",
					"-DCHIAKI_LIB_JSONC_EXTERNAL_PROJECT=ON",
					"-DCHIAKI_LIB_MINIUPNPC_EXTERNAL_PROJECT=ON",
					// Android's root store is not a file: the app writes the system roots here before it connects (rootsPem).
					// It has to be curl's own CA file, libchiaki reads it back to repair the chain of Sony's push server
					"-DCURL_CA_BUNDLE=/data/data/app.rps/cache/roots.pem",
					"-DCHIAKI_ENABLE_STEAM_SHORTCUT=OFF",
					"-DCHIAKI_ENABLE_STEAMDECK_NATIVE=OFF",
					"-DANDROID_STL=c++_shared",
					"-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
					"-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
					// optimized native code in every variant, the stream path is latency critical
					"-DCMAKE_BUILD_TYPE=Release"
				)
			}
		}
	}

	externalNativeBuild {
		cmake {
			path = file("src/main/cpp/CMakeLists.txt")
			version = "3.22.1"
		}
	}

	signingConfigs {
		// the release key, only where ~/.gradle/gradle.properties names it; everyone else signs with their debug key
		providers.gradleProperty("rps.signing.storeFile").orNull?.let { path ->
			create("rps") {
				storeFile = file(path)
				storePassword = providers.gradleProperty("rps.signing.password").get()
				keyAlias = "rps"
				keyPassword = storePassword
			}
		}
	}

	buildTypes {
		// debug builds too, so one replaces the installed other without losing the sign-in and the PS5 link
		val key = signingConfigs.findByName("rps") ?: signingConfigs.getByName("debug")
		debug {
			signingConfig = key
		}
		release {
			isMinifyEnabled = false
			signingConfig = key
		}
	}

	buildFeatures {
		compose = true
		prefab = true
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}
}

kotlin {
	compilerOptions {
		jvmTarget.set(JvmTarget.JVM_17)
		freeCompilerArgs.add("-opt-in=kotlin.ExperimentalUnsignedTypes")
	}
}

dependencies {
	implementation(platform(libs.androidx.compose.bom))
	implementation(libs.androidx.compose.ui)
	implementation(libs.androidx.compose.foundation)
	implementation(libs.androidx.activity.compose)
	implementation(libs.backdrop)
	implementation(libs.kyant.shapes)
	implementation(libs.oboe)
	implementation(libs.hiddenapibypass)
	implementation(libs.openxr.loader)
	androidTestImplementation(libs.androidx.test.runner)
	androidTestImplementation(libs.junit)
}
