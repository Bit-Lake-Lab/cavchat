package com.bitlakelab.cavchat.update

import java.io.File

/**
 * The commands an update runs on each OS, built here so the tests can read them: every path goes
 * as its own argument, never through a shell's parsing, and the helper scripts are constants that
 * take their values as arguments.
 */
object MacCommands {
    /**
     * What the new bundle's signature must satisfy: our bundle id, signed with a Developer ID
     * certificate (Apple's anchor, the Developer ID intermediate and leaf) of our team.
     */
    const val TEAM_ID = "PG4M46AS57"
    const val BUNDLE_ID = "com.bitlakelab.cavchat"
    const val REQUIREMENT = "identifier \"$BUNDLE_ID\" and anchor apple generic" +
        " and certificate 1[field.1.2.840.113635.100.6.2.6] and certificate leaf[field.1.2.840.113635.100.6.1.13]" +
        " and certificate leaf[subject.OU] = \"$TEAM_ID\""

    /** Mounts [dmg] read-only at [mount], out of Finder's sight (its sha256 is already checked). */
    fun attach(dmg: File, mount: File) =
        listOf("/usr/bin/hdiutil", "attach", "-nobrowse", "-readonly", "-noautoopen", "-noverify", "-mountpoint", mount.path, dmg.path)

    fun detach(mount: File, force: Boolean = false) =
        listOf("/usr/bin/hdiutil", "detach", mount.path) + if (force) listOf("-force") else emptyList()

    /** Copies a bundle with its attributes, signatures and links. */
    fun ditto(from: File, to: File) = listOf("/usr/bin/ditto", from.path, to.path)

    /** A strict check of [app]'s signature, nested code included, against [REQUIREMENT]. */
    fun verify(app: File) = listOf("/usr/bin/codesign", "--verify", "--deep", "--strict", "--verbose=2", "-R=$REQUIREMENT", app.path)

    /** Finder shows the DMG, for the user to drag the app in by hand. */
    fun open(file: File) = listOf("/usr/bin/open", file.path)

    /**
     * The helper that runs once the app has quit ([HELPER]): `sh <script> <pid> <bundle> <staged>
     * <result> [--env K=V]…`, the `--env` pairs going to `open` so the new app gets the variables
     * this one was started with (`CAVCHAT_DATA_DIR`…).
     */
    fun helper(script: File, pid: Long, bundle: File, staged: File, result: File, env: Map<String, String>) =
        listOf("/bin/sh", script.path, pid.toString(), bundle.path, staged.path, result.path) +
            env.toSortedMap().flatMap { (k, v) -> listOf("--env", "$k=$v") }

    /**
     * Waits for the app (`$1`) to quit, then swaps the staged bundle (`$3`, a sibling of `$2`, so
     * both renames stay on one volume) for the installed one, puts the old one back if the second
     * rename fails, writes the outcome to `$4` and opens the app at `$2` either way.
     */
    val HELPER = """
        #!/bin/sh
        # CavChat's updater: replaces the app once it has quit, then opens it again.
        pid="${'$'}1"; app="${'$'}2"; staged="${'$'}3"; result="${'$'}4"; shift 4
        n=0
        while kill -0 "${'$'}pid" 2>/dev/null; do
          n=${'$'}((n + 1))
          if [ "${'$'}n" -gt 600 ]; then echo "failed:timeout" > "${'$'}result"; rm -rf "${'$'}staged"; exit 1; fi
          sleep 0.2
        done
        old="${'$'}(dirname "${'$'}app")/.${'$'}(basename "${'$'}app").old-${'$'}${'$'}"
        if mv "${'$'}app" "${'$'}old"; then
          if mv "${'$'}staged" "${'$'}app"; then
            echo "ok" > "${'$'}result"
            rm -rf "${'$'}old"
          else
            mv "${'$'}old" "${'$'}app"
            echo "failed:swap" > "${'$'}result"
          fi
        else
          echo "failed:move" > "${'$'}result"
        fi
        rm -rf "${'$'}staged"
        exec /usr/bin/open -n "${'$'}@" "${'$'}app"
    """.trimIndent() + "\n"
}

object WindowsCommands {
    /**
     * `powershell -File <script> …` ([HELPER]): waits for [waitPids] (the app, and the model
     * runtime it ran when that is still exiting), runs the MSI, writes the outcome to [result] and
     * starts [exe] again.
     */
    fun helper(script: File, waitPids: List<Long>, msi: File, exe: File, result: File, log: File) = listOf(
        "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
        "-File", script.path,
        "-WaitPids", waitPids.joinToString(","),
        "-Msi", msi.path,
        "-Exe", exe.path,
        "-Result", result.path,
        "-Log", log.path,
    )

    /**
     * The MSI upgrades the installed app in place (its fixed upgrade code) with a progress window
     * and no questions but Windows' own permission prompt; it never restarts the computer. 3010 and
     * 1641 are successes that would want a restart; 1602 is the user's cancel (the permission
     * prompt included).
     */
    val HELPER = """
        param([string]${'$'}WaitPids, [string]${'$'}Msi, [string]${'$'}Exe, [string]${'$'}Result, [string]${'$'}Log)
        # CavChat's updater: installs the new version once the app has quit, then starts it again.
        ${'$'}deadline = (Get-Date).AddSeconds(120)
        foreach (${'$'}id in (${'$'}WaitPids -split ',' | Where-Object { ${'$'}_ })) {
          while ((Get-Process -Id ([int]${'$'}id) -ErrorAction SilentlyContinue) -and (Get-Date) -lt ${'$'}deadline) { Start-Sleep -Milliseconds 200 }
        }
        if ((Get-Date) -ge ${'$'}deadline) { Set-Content -Path ${'$'}Result -Value 'failed:timeout' -Encoding Ascii; exit 1 }
        try {
          ${'$'}p = Start-Process -FilePath "${'$'}env:SystemRoot\System32\msiexec.exe" -ArgumentList @('/i', "`"${'$'}Msi`"", '/passive', '/norestart', '/l*v', "`"${'$'}Log`"") -PassThru
          ${'$'}null = ${'$'}p.Handle
          ${'$'}p.WaitForExit()
          ${'$'}code = ${'$'}p.ExitCode
        } catch {
          ${'$'}code = 'start'
        }
        if (${'$'}code -eq 0 -or ${'$'}code -eq 3010 -or ${'$'}code -eq 1641) { ${'$'}text = 'ok' } else { ${'$'}text = "failed:msi:${'$'}code" }
        Set-Content -Path ${'$'}Result -Value ${'$'}text -Encoding Ascii
        Start-Process -FilePath ${'$'}Exe
    """.trimIndent() + "\r\n"
}

object LinuxCommands {
    /**
     * How to install [deb] over the installed package: as root directly (a container, a root
     * session), otherwise through `pkexec`, whose agent asks for the password in a window; apt
     * where there is one (it brings any new dependency), dpkg otherwise. Null without pkexec.
     */
    fun install(deb: File, isRoot: Boolean, hasPkexec: Boolean, hasAptGet: Boolean): List<String>? {
        val tool = if (hasAptGet) listOf("/usr/bin/apt-get", "install", "-y", deb.path) else listOf("/usr/bin/dpkg", "-i", deb.path)
        return when {
            isRoot -> tool
            hasPkexec -> listOf("/usr/bin/pkexec") + tool
            else -> null
        }
    }

    /** pkexec's answer when the user closed the password window. */
    const val PKEXEC_DISMISSED = 126

    /** pkexec's answer when it may not, or cannot ask (no agent in this session). */
    const val PKEXEC_REFUSED = 127

    /** The desktop's package installer opens [deb], for the user to install it by hand. */
    fun open(deb: File) = listOf("/usr/bin/xdg-open", deb.path)

    /** Starts [launcher] once [pid] has quit, in a session of its own so it outlives the app. */
    fun relaunch(pid: Long, launcher: File, hasSetsid: Boolean) =
        (if (hasSetsid) listOf("/usr/bin/setsid") else emptyList()) +
            listOf("/bin/sh", "-c", RELAUNCH, "cavchat-update", pid.toString(), launcher.path)

    const val RELAUNCH = "n=0; while kill -0 \"$1\" 2>/dev/null && [ \$n -lt 600 ]; do n=\$((n + 1)); sleep 0.2; done; exec \"$2\""
}
