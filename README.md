# NoCheatPlus

[![Build Status](https://ci.codemc.io/buildStatus/icon?job=Updated-NoCheatPlus%2FUpdated-NoCheatPlus)](https://ci.codemc.io/job/Updated-NoCheatPlus/job/Updated-NoCheatPlus/)
[![Discord](https://img.shields.io/discord/598285007496151098?label=Discord&logo=discord)](https://discord.gg/NASKHYc)
[![License](https://img.shields.io/badge/license-GPLv3-blue.svg)](LICENSE.txt)

Updated-NoCheatPlus is a server-side anti-cheat for Minecraft: Java Edition, continuing the line of development of the original NoCheatPlus plugin by [Asofold](https://github.com/asofold) and NeatMonster (originally forked from [NoCheat](https://github.com/md-5/NoCheat), by Evenprime). 
It detects and prevents players from abusing movement, combat, block interaction, inventory, chat,
vehicle, and protocol mechanics.


## Installation

1. Use a compatible CraftBukkit or Spigot server.
2. Download a NoCheatPlus build.
3. Place `NoCheatPlus.jar` in the server's `plugins` directory.
4. Start or restart the server.

> Avoid `/reload` when plugins are running. A server restart is safer when
> changing plugin or cross-plugin configuration.

**ProtocolLib is strongly recommended and, in practice, required for NCP to function.** NCP does not depend on ProtocolLib and will load
without it, but many fixes and checks rely on ProtocolLib to function correctly or at all.
Always download [ProtocolLib](https://www.spigotmc.org/resources/protocollib.1997/)
and make sure to use the version compatible with your server and NoCheatPlus
build. 

Do not edit `config.yml` with tabs. YAML indentation must use spaces.

## Documentation and support

- [Latest builds](https://ci.codemc.io/job/Updated-NoCheatPlus/job/Updated-NoCheatPlus/)
- [Issue tracker](https://github.com/Updated-NoCheatPlus/NoCheatPlus/issues)
- [Documentation](https://github.com/Updated-NoCheatPlus/Docs)
- [Compatibility debugging guide](docs/compat-debugging.md)
- [Discord](https://discord.gg/NASKHYc)
- [Legacy BukkitDev releases](https://dev.bukkit.org/projects/nocheatplus/files/)
- [Legacy SpigotMC releases](https://www.spigotmc.org/resources/nocheatplus2015-07-25.26/updates)

For plugin interoperability, also see
[CompatNoCheatPlus](https://github.com/Updated-NoCheatPlus/CompatNoCheatPlus).

## Building

NoCheatPlus uses Maven and targets Java 8-compatible sources.

Build the standard distribution:

```bash
mvn clean package
```

The resulting plugin is written to `target/NoCheatPlus.jar`.

The default build includes the reflection-based compatibility module but not
the dedicated, non-free compatibility modules. Dedicated modules depend on
server implementation jars that are not downloadable from public repositories.

Build every available compatibility module:

```bash
mvn clean package -P nonfree_build -P all
```

### Compatibility profiles

Activate `nonfree_build` together with one or more compatibility profiles:

| Profile | Supported range |
| :-- | :-- |
| `spigot1_12_r1` | Spigot 1.12 through 1.12.2 |
| `spigot1_11_r1` | Spigot 1.11.2 |
| `spigot1_10_r1` | Spigot 1.10 through 1.10.2 |
| `spigot1_9_r2` | Spigot 1.9.4 |
| `spigot1_9_r1` | Spigot 1.9 through 1.9.3 |
| `spigot1_8_r3` | Spigot 1.8.4 through 1.8.8 |
| `spigot1_8_r2` | Spigot 1.8.3 |
| `spigot1_8_r1` | Spigot 1.8 |
| `spigot1_7_r4` | CraftBukkit/Spigot 1.7.10 |
| `cblegacy` | Legacy CraftBukkit versions through 1.5 |
| `all` | All compatibility modules available in the build |

For example, build support for Spigot 1.12:

```bash
mvn clean package -P nonfree_build -P spigot1_12_r1
```

BuildTools can install the required server implementation jars into the local
Maven repository. Alternatively, dedicated modules can be enabled after
installing the matching jar manually with `maven-install-plugin`.

Native compatibility modules are not needed for modern server APIs starting
with Minecraft 1.13.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for coding and pull request conventions.
Bug reports and feature requests belong in the
[issue tracker](https://github.com/Updated-NoCheatPlus/NoCheatPlus/issues).

## License

NoCheatPlus is licensed under the
[GNU General Public License v3.0](LICENSE.txt).
