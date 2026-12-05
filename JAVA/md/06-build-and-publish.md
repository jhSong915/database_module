# 6. JAR 빌드 및 배포 가이드

이 모듈은 `java-library` + `maven-publish` 플러그인으로 구성되어 있어 **본체 JAR**, **소스 JAR(`-sources.jar`)**, **Javadoc JAR(`-javadoc.jar`)** 를 한 번에 빌드하고 다양한 저장소로 배포할 수 있습니다.

---

## 1. JAR 파일 빌드

```bash
# 테스트 포함 전체 빌드 (Windows: .\gradlew.bat clean build)
./gradlew clean build

# 테스트 생략하고 JAR만 빠르게 생성
./gradlew clean assemble
```

빌드가 완료되면 `build/libs/` 디렉토리에 아래 3개 파일이 생성됩니다:

- `database-module-2.0.0.jar` — 컴파일된 라이브러리 JAR (Spring Boot 4 자동 구성 메타데이터 포함)
- `database-module-2.0.0-sources.jar` — IDE 소스 탐색용
- `database-module-2.0.0-javadoc.jar` — API 문서용

> 버전 변경은 [build.gradle.kts](../build.gradle.kts) 상단의 `version = "2.0.0"` 값을 수정하면 됩니다.

---

## 2. 로컬 Maven 저장소 배포 (`~/.m2`) — 개발/단독 PC용

같은 PC의 다른 프로젝트에서 가장 빠르게 참조하는 방법입니다.

```bash
# 로컬 ~/.m2/repository 에 POM + JAR + sources + javadoc 설치
./gradlew publishToMavenLocal
```

### 다른 프로젝트에서 참조하기

**Gradle (`build.gradle.kts`)**
```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation("com.dbmodule:database-module:2.0.0")
}
```

**Maven (`pom.xml`)**
```xml
<dependency>
    <groupId>com.dbmodule</groupId>
    <artifactId>database-module</artifactId>
    <version>2.0.0</version>
</dependency>
```

---

## 3. GitHub Packages 배포 — 팀/조직 공유용 (권장)

`build.gradle.kts`에 GitHub Packages 저장소 설정이 이미 포함되어 있습니다. 환경변수 3개만 지정하면 즉시 배포됩니다.

### 1) 로컬에서 직접 배포

**Windows PowerShell**
```powershell
$env:GITHUB_REPOSITORY = "<OWNER>/<REPO>"
$env:GITHUB_ACTOR      = "<GITHUB_USERNAME>"
$env:GITHUB_TOKEN      = "<PERSONAL_ACCESS_TOKEN_WITH_WRITE_PACKAGES>"

.\gradlew.bat publishMavenJavaPublicationToGitHubPackagesRepository
```

**macOS / Linux**
```bash
export GITHUB_REPOSITORY="<OWNER>/<REPO>"
export GITHUB_ACTOR="<GITHUB_USERNAME>"
export GITHUB_TOKEN="<PERSONAL_ACCESS_TOKEN_WITH_WRITE_PACKAGES>"

./gradlew publishMavenJavaPublicationToGitHubPackagesRepository
```

### 2) GitHub Actions 자동 배포 예시 (`.github/workflows/publish.yml`)

태그(`v2.0.0` 등)를 푸시할 때 자동으로 테스트 후 GitHub Packages에 JAR를 배포하려면 아래 워크플로우를 추가하세요.

```yaml
name: Publish JAR to GitHub Packages

on:
  push:
    tags:
      - "v*"

permissions:
  contents: read
  packages: write

jobs:
  publish:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 21
      - uses: gradle/actions/setup-gradle@v4
      - name: Test and Publish
        env:
          GITHUB_ACTOR: ${{ github.actor }}
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
          GITHUB_REPOSITORY: ${{ github.repository }}
        run: ./gradlew test publishMavenJavaPublicationToGitHubPackagesRepository
```

### 3) 소비 프로젝트에서 GitHub Packages 참조 (`build.gradle.kts`)

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/<OWNER>/<REPO>")
        credentials {
            username = System.getenv("GITHUB_ACTOR") ?: findProperty("gpr.user") as String?
            password = System.getenv("GITHUB_TOKEN") ?: findProperty("gpr.key") as String?
        }
    }
}

dependencies {
    implementation("com.dbmodule:database-module:2.0.0")
}
```

---

## 4. 사내 Nexus / Artifactory 배포

`build.gradle.kts`는 `MAVEN_REPO_URL` 환경변수가 설정되면 커스텀 Maven 저장소(`CustomMaven`)를 자동 활성화합니다.

**Windows PowerShell**
```powershell
$env:MAVEN_REPO_URL      = "https://nexus.company.internal/repository/maven-releases/"
$env:MAVEN_REPO_USER     = "deployer"
$env:MAVEN_REPO_PASSWORD = "secret"

.\gradlew.bat publishMavenJavaPublicationToCustomMavenRepository
```

**macOS / Linux**
```bash
export MAVEN_REPO_URL="https://nexus.company.internal/repository/maven-releases/"
export MAVEN_REPO_USER="deployer"
export MAVEN_REPO_PASSWORD="secret"

./gradlew publishMavenJavaPublicationToCustomMavenRepository
```

---

## 5. JAR 파일 직접 복사(`libs/`) 방식 사용 시 주의사항

저장소 서버 없이 `build/libs/database-module-2.0.0.jar` 파일만 다른 프로젝트의 `libs/` 폴더로 복사해 참조할 수도 있습니다:

```kotlin
dependencies {
    implementation(files("libs/database-module-2.0.0.jar"))
}
```

> **주의**: `files(...)` 방식은 POM/Gradle 모듈 메타데이터를 읽지 않으므로 전이 의존성(HikariCP, 7종 JDBC 드라이버, MongoDB 드라이버, Spring Boot JDBC 등)이 자동으로 내려받아지지 않습니다. 전이 의존성까지 자동으로 포함하려면 **`publishToMavenLocal`**, **GitHub Packages**, 또는 **사내 Nexus/Artifactory** 배포를 권장합니다.

---

## 6. 릴리스 체크리스트

1. `build.gradle.kts`의 `version` 갱신 (예: `2.0.0` → `2.1.0`)
2. `./gradlew clean test`로 전체 테스트 통과 확인
3. `git commit` 및 릴리스 태그 생성 (`git tag v2.1.0 && git push origin v2.1.0`)
4. 저장소 배포 (`publishToMavenLocal` / `publishMavenJavaPublicationToGitHubPackagesRepository` / `publishMavenJavaPublicationToCustomMavenRepository`)
