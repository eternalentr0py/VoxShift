package dev.voxshift.app.root

import dev.voxshift.app.ModuleStatus

enum class Level { OK, WARN, FAIL, INFO }

data class Check(val title: String, val level: Level, val detail: String)

/**
 * Read-only environment checks. Every command here only reads state; nothing is mounted,
 * remounted, written, installed or changed. Root is used purely to be able to read
 * /data/adb/modules and logcat.
 */
object Diagnostics {
    private const val CMD_ID = "id -u"
    private const val CMD_SELINUX = "getenforce"
    private const val CMD_VB_STATE = "getprop ro.boot.verifiedbootstate"
    private const val CMD_VERITY = "getprop ro.boot.veritymode"
    private const val CMD_LOCKED = "getprop ro.boot.flash.locked"
    private const val CMD_MOUNTS = "cat /proc/mounts"
    private const val CMD_MODULES = "ls /data/adb/modules"
    const val CMD_HOOK_LOG = "logcat -d -t 300 -s VoxShiftHook:V"

    val ALLOWED = setOf(
        CMD_ID, CMD_SELINUX, CMD_VB_STATE, CMD_VERITY, CMD_LOCKED,
        CMD_MOUNTS, CMD_MODULES, CMD_HOOK_LOG,
    )

    private val SYSTEM_MOUNTS = setOf("/", "/system", "/vendor", "/product", "/system_ext", "/odm")

    fun run(bridgeRunning: Boolean, hookSeen: Boolean): List<Check> {
        val checks = ArrayList<Check>()

        val id = RootShell.runReadOnly(CMD_ID)
        if (id.ok && id.out.trim() == "0") {
            checks += Check("Root access", Level.OK, "Granted (uid 0). VoxShift only runs read-only commands, see Activity.")
        } else {
            checks += Check(
                "Root access", Level.FAIL,
                "Not granted. Open your KernelSU manager and allow VoxShift, then run the checks again. " +
                    "(The voice bridge itself works without root; root is only used for these checks.)",
            )
            checks += lsposedModuleCheck(null)
            checks += appChecks(bridgeRunning, hookSeen)
            return checks
        }

        val vb = RootShell.runReadOnly(CMD_VB_STATE).out.ifBlank { "unknown" }
        val verity = RootShell.runReadOnly(CMD_VERITY).out.ifBlank { "unknown" }
        val locked = RootShell.runReadOnly(CMD_LOCKED).out.ifBlank { "unknown" }
        checks += Check(
            "Verified boot", if (vb == "green") Level.OK else Level.INFO,
            "state: $vb · verity: $verity · bootloader locked: $locked. VoxShift does not change any of these.",
        )

        val se = RootShell.runReadOnly(CMD_SELINUX).out.ifBlank { "unknown" }
        checks += Check(
            "SELinux", Level.INFO,
            "$se. VoxShift does not need it changed and never changes it.",
        )

        checks += mountCheck()
        checks += lsposedModuleCheck(RootShell.runReadOnly(CMD_MODULES))
        checks += appChecks(bridgeRunning, hookSeen)
        return checks
    }

    private fun mountCheck(): Check {
        val r = RootShell.runReadOnly(CMD_MOUNTS)
        if (!r.ok) return Check("System partitions", Level.INFO, "Could not read /proc/mounts")
        val writable = ArrayList<String>()
        val overlays = ArrayList<String>()
        for (line in r.out.lineSequence()) {
            val f = line.split(' ')
            if (f.size < 4) continue
            val mp = f[1]
            if (mp !in SYSTEM_MOUNTS) continue
            val opts = f[3].split(',')
            if (f[2] == "overlay" || f[0] == "overlay") overlays += mp
            else if ("rw" in opts) writable += mp
        }
        return when {
            writable.isNotEmpty() -> Check(
                "System partitions", Level.WARN,
                "Mounted read-write: ${writable.joinToString()}. Something other than VoxShift made them writable; " +
                    "VoxShift never remounts anything.",
            )
            overlays.isNotEmpty() -> Check(
                "System partitions", Level.INFO,
                "Read-only, with runtime overlays on ${overlays.joinToString()} (from your root setup; they vanish on reboot).",
            )
            else -> Check("System partitions", Level.OK, "Read-only, as shipped.")
        }
    }

    private fun lsposedModuleCheck(ls: RootShell.Result?): Check {
        if (ls == null) return Check("LSPosed", Level.INFO, "Needs root to look. Skipped.")
        if (!ls.ok) {
            return Check("LSPosed", Level.INFO, "Could not list /data/adb/modules (${ls.err.ifBlank { "no access" }}).")
        }
        val names = ls.out.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val found = names.filter { it.contains("lsposed", true) || it.contains("zygisk", true) }
        return if (found.isNotEmpty()) {
            Check("LSPosed / Zygisk", Level.OK, "Found: ${found.joinToString()}")
        } else {
            Check(
                "LSPosed / Zygisk", Level.WARN,
                "No LSPosed or Zygisk module found. Install Zygisk Next and LSPosed through your root manager " +
                    "(modules vanish on reboot in temporary-root setups, so re-run your exploit first).",
            )
        }
    }

    private fun appChecks(bridgeRunning: Boolean, hookSeen: Boolean): List<Check> {
        val out = ArrayList<Check>()
        out += if (bridgeRunning) {
            Check("Voice bridge", Level.OK, "Listening on 127.0.0.1:47123 and the local socket.")
        } else {
            Check("Voice bridge", Level.INFO, "Off. Press the power button on the Voice tab.")
        }
        out += if (ModuleStatus.isActive()) {
            Check("Hook loaded in VoxShift", Level.OK, "LSPosed loaded this module into VoxShift itself.")
        } else {
            Check(
                "Hook loaded in VoxShift", Level.INFO,
                "Not detected. That is fine unless you ticked VoxShift in its own LSPosed scope; " +
                    "an app connecting on the Activity tab is the real proof.",
            )
        }
        out += if (hookSeen) {
            Check("A hooked app has connected", Level.OK, "Yes. The hook works in at least one app.")
        } else {
            Check(
                "A hooked app has connected", Level.INFO,
                "Not yet. Turn VoxShift on, tick an app in LSPosed, force-stop it and open it again.",
            )
        }
        return out
    }

    fun hookLog(): String {
        val r = RootShell.runReadOnly(CMD_HOOK_LOG, 8000)
        return when {
            !r.ok -> "Could not read logcat: ${r.err.ifBlank { "no root?" }}"
            r.out.isBlank() -> "Nothing logged yet. The hook writes here when an app loads it."
            else -> r.out
        }
    }
}
