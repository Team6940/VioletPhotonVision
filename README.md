# PhotonVision

[![Discord](https://img.shields.io/discord/725836368059826228?color=%23738ADB&label=Join%20our%20Discord&logo=discord&logoColor=white)](https://discord.gg/wYxTwym)

PhotonVision is the free, fast, and easy-to-use computer vision solution for the *FIRST* Robotics Competition. You can read an overview of our features [on our website](https://photonvision.org). You can find our comprehensive documentation [here](https://docs.photonvision.org).

The latest release of platform-specific jars and images is found [here](https://github.com/PhotonVision/photonvision/releases).

If you are interested in contributing code or documentation to the project, please [read our getting started page for contributors](https://docs.photonvision.org/en/latest/docs/contributing/index.html) and **[join the Discord](https://discord.gg/wYxTwym) to introduce yourself!** We hope to provide a welcoming community to anyone who is interested in helping.

## Documentation

- Our main documentation page: [docs.photonvision.org](https://docs.photonvision.org)
- Photon UI demo: [demo.photonvision.org](https://demo.photonvision.org)
- Javadocs: [javadocs.photonvision.org](https://javadocs.photonvision.org)
- C++ Doxygen: [cppdocs.photonvision.org](https://cppdocs.photonvision.org)

## Authors

<a href="https://github.com/PhotonVision/photonvision/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=PhotonVision/photonvision" />
</a>

## Building

Gradle is used for all C++ and Java code, and pnpm is used for the web UI. Instructions to compile PhotonVision yourself can be found [in our docs](https://docs.photonvision.org/en/latest/docs/contributing/building-photon.html#compiling-instructions).

You can run one of the many built in examples straight from the command line, too! They contain a fully featured robot project, and some include simulation support. The projects can be found inside the [`photonlib-java-examples`](photonlib-java-examples) and [`photonlib-cpp-examples`](photonlib-cpp-examples) subdirectories, respectively. Instructions for running these examples directly from the repo are found [in the docs](https://docs.photonvision.org/en/latest/docs/contributing/building-photon.html#running-examples).

## Building and deploying to a coprocessor (Team 6940 fork)

Our boards are arm64. A plain `shadowJar` does not pick up the targeting JNI libraries, so build those for arm64 first:

```powershell
.\gradlew.bat :photon-targeting:photontargetingJNILinuxarm64ReleaseSharedLibrary :photon-targeting:photontargetingLinuxarm64ReleaseSharedLibrary
.\gradlew.bat shadowJar -PArchOverride=linuxarm64
.\gradlew.bat deploy -PArchOverride=linuxarm64 -PtgtIP="192.168.137.42" -PtgtUser=photon -PtgtPw=vision
```

The build targets Java 25, so `JAVA_HOME` has to point at the 2027 alpha JDK. Building with the 2026 JDK (Java 17) produces a jar the board rejects with `UnsupportedClassVersionError`:

```powershell
$env:JAVA_HOME="C:\Users\Public\wpilib\2027_alpha7\jdk"
```

`shadowJar` bundles `photon-client/dist` and the prebuilt Sphinx output in `docs/build/html`. Run `.\gradlew.bat buildAndCopyUI` when the UI changed, and rebuild the docs with `python -m sphinx -b html docs/source docs/build/html`; without that directory the Documentation tab 404s.

If `deploy` aborts part way it can leave the service stopped, so check `systemctl is-active photonvision` before assuming the board is running.

### Connecting to the board from Windows

The board has no display, so it is reached over a USB-Ethernet adapter. Windows Internet Connection Sharing (ICS) is what makes that link work — it pins the host side of the adapter to `192.168.137.1/24` and it is also the DHCP server that gives the board an address. Without ICS the board has no address on that link at all.

1. Plug the board into the USB-Ethernet adapter.
2. Run `ncpa.cpl` to open Network Connections, then open **Properties** on the **uplink** adapter — the Wi-Fi one, *not* the Ethernet adapter — and on the **Sharing** tab tick *Allow other network users to connect through this computer's internet connection*, pick the USB-Ethernet adapter as the home networking connection, and click OK. Windows then pins the adapter to `192.168.137.1/24` itself and marks it as shared.

The host side should then be at the address ICS owns:

```powershell
Get-NetIPAddress -AddressFamily IPv4 | Where-Object InterfaceAlias -eq 'name of the adapter'
# IPAddress 192.168.137.1  PrefixLength 24
```

The lease the board receives is dynamic and changes between reboots, so the address from last session is usually stale. `.\scripts\find-board.ps1` sweeps the local subnets, identifies a host as PhotonVision by its `/api/status` reply, and reports where `photonvision.local` resolves:

```powershell
.\scripts\find-board.ps1                                  # every /24 this machine is on
.\scripts\find-board.ps1 -Subnet 192.168.137 -IncludeSsh   # only the board link, plus port 22
```

SSH is `photon` / `vision` — the image prints both on the login banner — password auth stays enabled, and `sudo` does not prompt. Key auth is what makes repeated commands and `scp` non-interactive:

```powershell
ssh-keygen -t ed25519 -C "team-6940"   # only if %USERPROFILE%\.ssh\id_ed25519 does not exist yet
Get-Content $env:USERPROFILE\.ssh\id_ed25519.pub | ssh photon@192.168.137.42 "mkdir -p ~/.ssh && chmod 700 ~/.ssh && cat >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys"
ssh photon@192.168.137.42              # must no longer ask for the password
```

Windows already ships the OpenSSH client (`ssh -V`), and the sweep script only uses built-in cmdlets, so nothing has to be installed.

`photonvision.local` resolves over mDNS, but SSH stores host keys per name: after a reflash, or with more than one board on the link, that name fails verification while the IP keeps working. `ssh-keygen -R photonvision.local` drops the stale entry.

### Java runtime on the board

The official image ships Java 17, which cannot load our Java 25 jar, so the board runtime has to be upgraded. A JRE is enough, the server does not compile anything. Fetch it on the Windows side and copy it across: the board only reaches the internet through the shared Wi-Fi link, which is far slower than the USB-Ethernet cable.

```powershell
curl.exe -fL --ssl-no-revoke -o "$env:TEMP\jre25.tar.gz" `
    "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jre_aarch64_linux_hotspot_25.0.5.1_2.tar.gz"
scp "$env:TEMP\jre25.tar.gz" photon@192.168.137.42:/tmp/jre25.tar.gz
```

`--ssl-no-revoke` works around this machine's certificate revocation check; a host that does not need it can drop the flag. The tarball is ~60 MB.

Then on the board:

```bash
sudo mkdir -p /opt/java25
sudo tar -xzf /tmp/jre25.tar.gz -C /opt/java25 --strip-components=1
/opt/java25/bin/java -version   # openjdk version "25.0.5.1" Temurin-25.0.5.1+2
sudo rm /tmp/jre25.tar.gz
```

Point the service at it, otherwise `photonvision.service` keeps starting the system Java:

```bash
sudo sed -i 's|^ExecStart=.*|ExecStart=/opt/java25/bin/java -Xmx512m -jar /opt/photonvision/photonvision.jar|' \
    /etc/systemd/system/photonvision.service
sudo systemctl daemon-reload
sudo systemctl restart photonvision
```

This is a change to the board's own filesystem, not to the image, so reflashing the board undoes it. `journalctl -u photonvision -n 50` shows `UnsupportedClassVersionError` if a freshly imaged board was deployed to without doing it again.

## Gradle Arguments

Note that these are case sensitive!

* `-PArchOverride=foobar`: builds for a target system other than your current architecture. [Valid overrides](https://github.com/wpilibsuite/wpilib-tool-plugin/blob/main/src/main/java/edu/wpi/first/tools/NativePlatforms.java) are:
    * winx86-64
    * winarm64
    * macx86-64
    * macarm64
    * linuxx86-64
    * linuxarm64
    * linuxathena
- `-PtgtIP`: Specifies where `./gradlew deploy` should try to copy the fat JAR to
- `-PtgtUser`: Specifies custom username for `./gradlew deploy` to SSH into
- `-PtgtPw`: Specifies custom password for `./gradlew deploy` to SSH into
- `-Pprofile`: enables JVM profiling
- `-PwithSanitizers`: On Linux, enables `-fsanitize=address,undefined,leak`

If you're cross-compiling, you'll need the WPILib toolchain installed. This must be done via Gradle: for example `./gradlew installArm64Toolchain` or `./gradlew installSystemCoreToolchain`

## Out-of-Source Dependencies

PhotonVision uses the following additional out-of-source repositories for building code.

- Base system images for supported coprocessors: https://github.com/PhotonVision/photon-image-modifier
- C++ driver for Raspberry Pi CSI cameras: https://github.com/PhotonVision/photon-libcamera-gl-driver
- JNI code for [mrcal](https://mrcal.secretsauce.net/): https://github.com/PhotonVision/mrcal-java
- JNI code for RKNN: https://github.com/PhotonVision/rknn_jni
- JNI code for Rubik Pi NPU: https://github.com/PhotonVision/rubik_jni

## Acknowledgments

PhotonVision was forked from [Chameleon Vision](https://github.com/Chameleon-Vision/chameleon-vision/). Thank you to everyone who worked on the original project.

* [WPILib](https://github.com/wpilibsuite) - Specifically [allwpilib](https://github.com/wpilibsuite/allwpilib) and [their build of OpenCV](https://github.com/wpilibsuite/thirdparty-opencv).
* [Apache Commons](https://commons.apache.org/) - Specifically [Commons IO](https://commons.apache.org/proper/commons-io/)
* [picocli](https://picocli.info)
* [diozero](https://www.diozero.com/)
* [EJML](https://github.com/lessthanoptimal/ejml)
* [Javalin](https://javalin.io/)
* [JSON](https://json.org)
* [Avaje](https://avaje.io) - Specifically [jsonb](https://avaje.io/jsonb/)
* [MessagePack for Java](https://github.com/msgpack/msgpack-java)
* [OSHI](https://github.com/oshi/oshi)
* [QuickBuffers](https://github.com/HebiRobotics/QuickBuffers)
* [SQLite JDBC](https://github.com/xerial/sqlite-jdbc)
* [ZT ZIP](https://github.com/zeroturnaround/zt-zip)

## License

PhotonVision is licensed under the [GNU General Public License](https://www.gnu.org/licenses/gpl-3.0.html).

## Meeting Notes

Our [meeting notes](https://github.com/PhotonVision/photonvision/wiki/PhotonVision-Meeting-Notes) can be found in the wiki section of this repository.
