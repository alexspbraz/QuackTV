// Security floors for libraries the build tools pull in. Drop a line once the plugin asks for that version itself.
buildscript {
    dependencies {
        constraints {
            classpath("com.google.guava:guava:33.8.0-android")
            classpath("org.bouncycastle:bcprov-jdk18on:1.85")
            classpath("org.bouncycastle:bcpkix-jdk18on:1.85")
            classpath("org.bitbucket.b_c:jose4j:0.9.6")
            classpath("org.jdom:jdom2:2.0.6.1")
            classpath("org.apache.commons:commons-lang3:3.18.0")
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}

// The same floors for the tool configurations inside each module (KSP, lint, test platform).
allprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            val floor = when ("${requested.group}:${requested.name}") {
                "com.google.guava:guava" -> "33.7.2-" + if (requested.version.orEmpty().endsWith("android")) "android" else "jre"
                "org.bouncycastle:bcprov-jdk18on", "org.bouncycastle:bcpkix-jdk18on" -> "1.85"
                "org.apache.commons:commons-lang3" -> "3.18.0"
                "org.apache.httpcomponents:httpclient" -> "4.5.14"
                else -> null
            }
            if (floor != null) useVersion(floor)
        }
    }
}
