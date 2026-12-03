package dev.droidruntime.engine

enum class Category { Browser, Runtime, Service, Tooling }

/**
 * Declarative installation recipe. Every command referenced here is an operation of the bundled
 * helper script (assets/drt.sh); packages are validated again inside the helper.
 */
data class Recipe(
    val id: String,
    val name: String,
    val description: String,
    val category: Category,
    /** `uname -m` values the Termux package is built for. */
    val archs: Set<String>,
    /** Recipe ids that must be installed first. */
    val dependsOn: List<String> = emptyList(),
    /** Termux repository packages enabled before installing (e.g. x11-repo). */
    val repos: List<String> = emptyList(),
    val packages: List<String>,
    val approxSizeMb: Int,
    /** Custom install operation instead of the generic package install. */
    val installOp: String? = null,
    val verify: List<String> = listOf("verify", id),
    val start: List<String>? = null,
    val stop: List<String>? = null,
    /** Line prefix in `svc-status` output used for status detection, null if not a daemon. */
    val statusKey: String? = null,
    val uninstallPackages: List<String> = packages,
) {
    val installJobId get() = "install-$id"
    val isDaemon get() = start != null
}

object Recipes {
    private val ALL_ARCH = setOf("aarch64", "armv7l", "armv8l", "i686", "x86_64")
    private val ARCH64 = setOf("aarch64", "x86_64")

    val base = Recipe(
        "base", "Base tools", "jq, unzip, procps and curl used by DroidRuntime itself.",
        Category.Tooling, ALL_ARCH, packages = listOf("jq", "unzip", "procps", "curl", "coreutils", "util-linux"),
        approxSizeMb = 15, verify = listOf("pkgs", "jq", "unzip"),
    )
    val chromium = Recipe(
        "chromium", "Chromium", "Native Termux Chromium build from x11-repo. Supports headless mode and visible mode through Termux:X11.",
        Category.Browser, ARCH64, dependsOn = listOf("base"), repos = listOf("x11-repo"),
        packages = listOf("chromium"), approxSizeMb = 900,
    )
    val x11 = Recipe(
        "x11", "Window support", "Termux:X11 server plus Openbox, which keeps the browser window sized to the screen. Requires the Termux:X11 Android app.",
        Category.Browser, ALL_ARCH, repos = listOf("x11-repo"), packages = listOf("termux-x11-nightly", "openbox"), approxSizeMb = 70,
        verify = listOf("pkgs", "termux-x11-nightly", "openbox"),
    )
    val nodejs = Recipe("nodejs", "Node.js", "JavaScript runtime with npm.", Category.Runtime, ALL_ARCH,
        packages = listOf("nodejs"), approxSizeMb = 120)
    val python = Recipe("python", "Python", "Python 3 interpreter with pip.", Category.Runtime, ALL_ARCH,
        packages = listOf("python"), approxSizeMb = 150)
    val postgresql = Recipe("postgresql", "PostgreSQL", "Relational database. Cluster is created on first start in \$PREFIX/var/lib/postgresql.",
        Category.Service, ALL_ARCH, packages = listOf("postgresql"), approxSizeMb = 90,
        start = listOf("svc", "start", "postgresql"), stop = listOf("svc", "stop", "postgresql"), statusKey = "postgresql")
    val redis = Recipe("redis", "Redis", "In-memory key/value store, listens on 127.0.0.1:6379.", Category.Service, ALL_ARCH,
        packages = listOf("redis"), approxSizeMb = 10,
        start = listOf("svc", "start", "redis"), stop = listOf("svc", "stop", "redis"), statusKey = "redis")
    val nginx = Recipe("nginx", "Nginx", "Web server. Termux default config serves \$PREFIX/share/nginx/html on port 8080.",
        Category.Service, ALL_ARCH, packages = listOf("nginx"), approxSizeMb = 5,
        start = listOf("svc", "start", "nginx"), stop = listOf("svc", "stop", "nginx"), statusKey = "nginx")
    val playwright = Recipe("playwright", "Playwright", "playwright-core (Node) driving Termux Chromium over CDP. Bundled Playwright browsers do not run on Android.",
        Category.Tooling, ARCH64, dependsOn = listOf("nodejs", "chromium"), packages = listOf("nodejs"), approxSizeMb = 15,
        installOp = "playwright-setup", uninstallPackages = emptyList())

    val all = listOf(base, chromium, x11, nodejs, python, postgresql, redis, nginx, playwright)
    val services = listOf(nodejs, python, postgresql, redis, nginx)
    fun byId(id: String) = all.first { it.id == id }
    val trackedPackages = all.flatMap { it.packages }.distinct()
}
