plugins {
    id("com.android.application") version "9.1.0" apply false
}

// OneDrive 폴더 안에서는 동기화가 빌드 파일을 잠글 수 있어 산출물을 밖으로 뺀다.
if ("OneDrive" in rootDir.path) {
    allprojects {
        layout.buildDirectory = File(System.getProperty("user.home"), ".top-status-island-build/$name")
    }
}
