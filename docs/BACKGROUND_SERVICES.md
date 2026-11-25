# Running Omnix BackOffice as a Background Service

For most single-workstation users on **Windows, macOS, and KDE/XFCE Linux**, simply enabling **Start at Operating System Login** in **Settings → Connectivity → Daemon & Local API** is the easiest setup — it starts BackOffice with `--daemon` in the system tray/menu bar with native OS notifications.

If you want a **headless always-on background service** (auto-restart on crash, boot-time startup before login, or a dedicated home server / NAS / VPS), use the platform guides below.

> **Auto-Attach GUI:** Whenever a local headless service is running on `127.0.0.1:8090`, launching the **Omnix BackOffice** desktop app normally (with no extra flags) automatically detects it and attaches in thin-client mode. Closing the GUI window leaves the background service running.

---

## Notification Support Summary

Both **Desktop Notifications** and **Email Alerts (SMTP)** are configurable in **Settings → Connectivity → Daemon & Local API** and apply across all deployment modes (desktop GUI, `--daemon`, and headless services). Email alerts reuse the SMTP server configured in **Storefront → Email** and automatically rate-limit repeated warnings (24h cooldown).

| Deployment Mode | Desktop Toast Popups | Email Alerts (Optional) | Omnix Pulse & GUI Badges |
| :--- | :--- | :--- | :--- |
| Desktop `--daemon` (Windows / macOS / KDE / XFCE) | Yes (native system tray, toggleable) | Yes (SMTP) | Yes |
| Desktop `--daemon` (Linux GNOME) | Yes (`notify-send`, toggleable) | Yes (SMTP) | Yes |
| Linux `systemd --user` (logged-in workstation) | Yes (`notify-send` via user D-Bus, toggleable) | Yes (SMTP) | Yes |
| Linux system-wide `systemd` (`/etc/systemd/system`) | No (no desktop D-Bus session) | Yes (SMTP) | Yes |
| macOS `launchd` headless (`LaunchAgent` / `LaunchDaemon`) | No (headless, no GUI/tray) | Yes (SMTP) | Yes |
| Windows Service (Session 0) / headless Task Scheduler | No (Session 0 isolation) | Yes (SMTP) | Yes |

---

## Linux (`systemd`)

Two ready-to-use unit templates are included in `docs/`:

### Per-User Workstation Service (`docs/omnix-backoffice.service`)
Runs in your user session with automatic crash recovery, `journalctl` logging, and GNOME `notify-send` desktop notifications:

```bash
mkdir -p ~/.config/systemd/user
cp docs/omnix-backoffice.service ~/.config/systemd/user/omnix-backoffice.service
systemctl --user daemon-reload
systemctl --user enable --now omnix-backoffice

# Optional: start at boot even before logging into GNOME
loginctl enable-linger "$USER"

# Inspect logs
journalctl --user -u omnix-backoffice -f
```

### System-Wide Server Service (`docs/omnix-backoffice-system.service`)
For a headless NAS, VPS, or home server running under a dedicated unprivileged `omnix` user. See the header comments in [omnix-backoffice-system.service](omnix-backoffice-system.service) for full setup steps, `/etc/omnix-backoffice/daemon.env`, and `systemd` hardening options.

---

## macOS (`launchd`)

### Per-User Headless `LaunchAgent`
Save the following as `~/Library/LaunchAgents/org.edranor.omnix.backoffice.headless.plist` (replace `<your-username>` with your macOS username):

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN"
  "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>org.edranor.omnix.backoffice.headless</string>
    <key>ProgramArguments</key>
    <array>
        <string>/Applications/Omnix BackOffice.app/Contents/MacOS/Omnix BackOffice</string>
        <string>--headless</string>
    </array>
    <key>RunAtLoad</key>
    <true/>
    <key>KeepAlive</key>
    <true/>
    <key>StandardOutPath</key>
    <string>/Users/<your-username>/Library/Logs/omnix-backoffice.log</string>
    <key>StandardErrorPath</key>
    <string>/Users/<your-username>/Library/Logs/omnix-backoffice.err.log</string>
</dict>
</plist>
```

Load and start it:

```bash
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/org.edranor.omnix.backoffice.headless.plist
```

To stop and remove it:

```bash
launchctl bootout gui/$(id -u) ~/Library/LaunchAgents/org.edranor.omnix.backoffice.headless.plist
```

### System-Wide Boot-Time `LaunchDaemon` (Mac Mini / Home Server)
To start at boot before anyone logs in, place the `.plist` in `/Library/LaunchDaemons/org.edranor.omnix.backoffice.headless.plist` (owned by `root:wheel`, mode `644`), add `<key>UserName</key><string><your-username></string>`, optionally add an `EnvironmentVariables` dict (`OMNIX_API_HOST`, `OMNIX_API_TOKEN`, `OMNIX_DATA_DIR`), and load it with:

```bash
sudo launchctl bootstrap system /Library/LaunchDaemons/org.edranor.omnix.backoffice.headless.plist
```

*(Note: Disable **Start at Operating System Login** in Settings if you use a headless `LaunchAgent`/`LaunchDaemon` so two instances aren't started at login.)*

---

## Windows

### Option A: Windows Task Scheduler (Built-In, Zero Extra Tools)
Starts BackOffice headless at boot before login and restarts it on failure:

1. Open **Task Scheduler** → **Create Task...**
2. **General tab:**
   - Name: `Omnix BackOffice Service`
   - Select **Run whether user is logged on or not**
3. **Triggers tab:**
   - **New...** → Begin the task: **At startup**
4. **Actions tab:**
   - **New...** → Action: **Start a program**
   - Program/script: `"%LOCALAPPDATA%\Programs\Omnix BackOffice\Omnix BackOffice.exe"` *(or your installed path)*
   - Add arguments: `--headless`
5. **Settings tab:**
   - Uncheck **Stop the task if it runs longer than...**
   - Check **If the task fails, restart every:** `1 minute` (up to `3` times)

### Option B: True Windows Service (`services.msc`) via WinSW or NSSM
Standard JVM binaries do not implement the Windows Service Control Manager (`SCM`) API directly, so wrap the executable with [WinSW](https://github.com/winsw/winsw) (single XML config) or [NSSM](https://nssm.cc/).

Example **WinSW** configuration (`omnix-backoffice-service.xml` alongside `winsw.exe`):

```xml
<service>
  <id>OmnixBackOffice</id>
  <name>Omnix BackOffice Service</name>
  <description>Omnix BackOffice headless commerce and storefront sync daemon.</description>
  <executable>C:\Program Files\Omnix BackOffice\Omnix BackOffice.exe</executable>
  <arguments>--headless</arguments>
  <env name="OMNIX_DATA_DIR" value="C:\ProgramData\OmnixBackOffice" />
  <!-- Optional: expose on LAN / Tailscale -->
  <!-- <env name="OMNIX_API_HOST" value="0.0.0.0" /> -->
  <!-- <env name="OMNIX_API_TOKEN" value="change-me-to-a-strong-token" /> -->
  <log mode="roll-by-size">
    <sizeThreshold>10240</sizeThreshold>
    <keepFiles>5</keepFiles>
  </log>
  <onfailure action="restart" delay="10 sec" />
</service>
```

Install and start from an elevated PowerShell prompt:

```powershell
.\winsw.exe install omnix-backoffice-service.xml
.\winsw.exe start omnix-backoffice-service.xml
```

*(Note: Because Windows Services run in isolated **Session 0**, desktop toast popups are not shown; use **Omnix Pulse** for mobile alerts or run the built-in desktop `--daemon` tray mode if you want Windows desktop notifications.)*
