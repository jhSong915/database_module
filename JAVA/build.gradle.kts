plugins {
    `java-library`
    `maven-publish`
}

group = "com.dbmodule"
version = "2.0.0"

val springBootVersion = "4.2.0"
val mybatisSpringBootVersion = "4.1.0"
val sqliteJdbcVersion = "3.49.1.0"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    withSourcesJar()
    withJavadocJar()
}

dependencies {
    val bootBom = platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion")
    api(bootBom)
    compileOnly(bootBom)
    annotationProcessor(bootBom)
    testImplementation(bootBom)
    testRuntimeOnly(bootBom)

    // Spring Boot 4.2.0 JDBC / Auto-Configuration / HikariCP / SLF4J
    api("org.springframework.boot:spring-boot-starter-jdbc")
    api("org.springframework.boot:spring-boot-autoconfigure")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    // 7종 RDBMS 공식 JDBC 드라이버 (Spring Boot 4.2.0 BOM 버전 자동 관리 + SQLite 최신판)
    implementation("com.microsoft.sqlserver:mssql-jdbc")
    implementation("com.oracle.database.jdbc:ojdbc11")
    implementation("com.mysql:mysql-connector-j")
    implementation("org.mariadb.jdbc:mariadb-java-client")
    implementation("org.postgresql:postgresql")
    implementation("com.h2database:h2")
    implementation("org.xerial:sqlite-jdbc:$sqliteJdbcVersion")

    // NoSQL: MongoDB 공식 Sync Driver (Spring Boot 4.2.0 BOM 관리, 기본 포함)
    api("org.mongodb:mongodb-driver-sync")

    // 선택적 ORM / ODM 연동 지원 (Spring Boot 4.2.0 Hibernate ORM 7.x, MyBatis 4.1.0, Spring Data MongoDB)
    compileOnly("org.springframework.boot:spring-boot-starter-data-jpa")
    compileOnly("org.hibernate.orm:hibernate-community-dialects")
    compileOnly("org.mybatis.spring.boot:mybatis-spring-boot-starter:$mybatisSpringBootVersion")
    compileOnly("org.springframework.boot:spring-boot-starter-data-mongodb")

    // 테스트 (Spring Boot 4.2.0 Test + JPA/Hibernate 7 + MyBatis 4.1.0 + Spring Data MongoDB)
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa")
    testImplementation("org.hibernate.orm:hibernate-community-dialects")
    testImplementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:$mybatisSpringBootVersion")
    testImplementation("org.springframework.boot:spring-boot-starter-data-mongodb")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

tasks.withType<Javadoc>().configureEach {
    options.encoding = "UTF-8"
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:none", "-quiet")
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                name.set("Database Module")
                description.set("Unified JDK 21+ & Spring Boot 4.2.0 database module for 7 RDBMS and MongoDB")
            }
        }
    }

    repositories {
        // 1. GitHub Packages (환경변수 GITHUB_REPOSITORY, GITHUB_ACTOR, GITHUB_TOKEN 설정 시 활성화)
        val githubRepo = System.getenv("GITHUB_REPOSITORY")
        if (!githubRepo.isNullOrBlank()) {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/$githubRepo")
                credentials {
                    username = System.getenv("GITHUB_ACTOR")
                    password = System.getenv("GITHUB_TOKEN")
                }
            }
        }

        // 2. 사내 Nexus / Artifactory 등 커스텀 Maven 저장소 (MAVEN_REPO_URL 설정 시 활성화)
        val customRepoUrl = System.getenv("MAVEN_REPO_URL")
        if (!customRepoUrl.isNullOrBlank()) {
            maven {
                name = "CustomMaven"
                url = uri(customRepoUrl)
                isAllowInsecureProtocol = customRepoUrl.startsWith("http://")
                credentials {
                    username = System.getenv("MAVEN_REPO_USER")
                    password = System.getenv("MAVEN_REPO_PASSWORD")
                }
            }
        }
    }
}
