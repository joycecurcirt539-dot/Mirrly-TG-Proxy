//! Comprehensive categorized domain suffix database for Russia (2026).
//!
//! Uses a static label-boundary suffix index (`OnceLock<HashMap<&'static str, DnsCategory>>`)
//! so any hostname is classified in `O(label_count)` (~2-4 hash probes) with
//! automatic most-specific-subdomain precedence (e.g. `youtubei.googleapis.com`
//! resolves to `VideoStreams` while `generativelanguage.googleapis.com` resolves
//! to `Ai`, and `grok.x.com` resolves to `Ai` while `x.com` resolves to `Social`).

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DnsCategory {
    Ai,
    Games,
    Music,
    Social,
    WorkDev,
    Cinema,
    VideoStreams,
}

impl DnsCategory {
    pub const ALL: [Self; 7] = [
        Self::Ai,
        Self::Games,
        Self::Music,
        Self::Social,
        Self::WorkDev,
        Self::Cinema,
        Self::VideoStreams,
    ];

    /// Default categories enabled in Selective ("Выборочный") mode.
    /// `Cinema` and `VideoStreams` (YouTube / Twitch) are OFF by default so
    /// Russian users keep ad-free YouTube & Twitch via native WARP GeoIP.
    pub const DEFAULT_SELECTIVE: [Self; 5] = [
        Self::Ai,
        Self::Games,
        Self::Music,
        Self::Social,
        Self::WorkDev,
    ];

    pub const fn wire_id(self) -> &'static str {
        match self {
            Self::Ai => "ai",
            Self::Games => "games",
            Self::Music => "music",
            Self::Social => "social",
            Self::WorkDev => "work_dev",
            Self::Cinema => "cinema",
            Self::VideoStreams => "video_streams",
        }
    }

    pub fn from_wire(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "ai" | "neural" => Some(Self::Ai),
            "games" | "gaming" => Some(Self::Games),
            "music" | "audio" => Some(Self::Music),
            "social" | "socials" => Some(Self::Social),
            "work_dev" | "work" | "dev" | "software" => Some(Self::WorkDev),
            "cinema" | "movies" => Some(Self::Cinema),
            "video_streams" | "video" | "youtube_twitch" => Some(Self::VideoStreams),
            _ => None,
        }
    }
}

pub fn default_enabled_categories() -> HashSet<DnsCategory> {
    DnsCategory::DEFAULT_SELECTIVE.into_iter().collect()
}

pub fn parse_enabled_categories(raw: &[String]) -> HashSet<DnsCategory> {
    raw.iter()
        .filter_map(|item| DnsCategory::from_wire(item))
        .collect()
}

/// Discovery of Designated Resolvers (RFC 9462) and browser internal DoH
/// bootstrap / canary domains. In Selective and Full modes these MUST receive
/// `NXDOMAIN` so Android `DnsResolver`, Chrome, Brave, Firefox, and WebView
/// do not silently upgrade `192.0.2.3` -> `https://1.1.1.1/dns-query` and
/// bypass port-53 L3 DNS routing.
const DOH_BYPASS_AND_CANARY_SUFFIXES: &[&str] = &[
    "resolver.arpa",
    "_dns.resolver.arpa",
    "use-application-dns.net",
    "mask.icloud.com",
    "mask-h2.icloud.com",
    "chrome.cloudflare-dns.com",
    "mozilla.cloudflare-dns.com",
    "cloudflare-dns.com",
    "one.one.one.one",
    "dns.google",
    "dns64.dns.google",
    "dns.quad9.net",
    "dns9.quad9.net",
    "dns10.quad9.net",
    "dns11.quad9.net",
    "doh.opendns.com",
    "doh.familyshield.opendns.com",
    "dns.nextdns.io",
    "doh.cleanbrowsing.org",
    "dns.adguard-dns.com",
    "unfiltered.adguard-dns.com",
];

/// Returns `true` if `qname` is a DDR / browser-DoH canary or public DoH
/// bootstrap domain that would bypass L3 split-DNS if resolved via 1.1.1.1.
pub fn is_doh_canary_or_bootstrap(qname: &str) -> bool {
    let host = qname.trim_end_matches('.').to_ascii_lowercase();
    if host.is_empty() {
        return false;
    }
    DOH_BYPASS_AND_CANARY_SUFFIXES
        .iter()
        .any(|suffix| host == *suffix || host.strip_suffix(suffix).is_some_and(|p| p.ends_with('.')))
}

/// 1. AI, LLMs, Coding Agents, Image/Voice/Video Generators & Geo-Gate SDKs (Sora excluded).
pub const AI_DOMAINS: &[&str] = &[
    // OpenAI / ChatGPT + Geo-Gate / Feature-Flag / Voice / Auth SDKs
    "chatgpt.com",
    "openai.com",
    "oaistatic.com",
    "oaiusercontent.com",
    "openaiazure.com",
    "featuregates.org",
    "statsigapi.net",
    "statsig.com",
    "prodregistryv2.org",
    "beyondwickedmapping.org",
    "livekit.cloud",
    "arkoselabs.com",
    "funcaptcha.com",
    "workos.com",
    "authkit.app",
    "intercom.io",
    "intercomcdn.com",
    // Google Gemini / AI Studio / Labs / NotebookLM / Jules / Stitch / Robin Android RPC
    "gemini.google.com",
    "bard.google.com",
    "aistudio.google.com",
    "makersuite.google.com",
    "generativelanguage.googleapis.com",
    "alkalimakersuite-pa.clients6.google.com",
    "alkali-pa.clients6.google.com",
    "robinfrontend-pa.googleapis.com",
    "robin-pa.googleapis.com",
    "proactivebackend-pa.googleapis.com",
    "aisandbox-pa.googleapis.com",
    "aratea-pa.googleapis.com",
    "scone-pa.clients6.google.com",
    "signaler-pa.clients6.google.com",
    "waa-pa.clients6.google.com",
    "ogads-pa.clients6.google.com",
    "peoplestack-pa.clients6.google.com",
    "assistant-s3-pa.googleapis.com",
    "optimizationguide-pa.googleapis.com",
    "clients6.google.com",
    "notebooklm.google",
    "notebooklm.google.com",
    "labs.google",
    "labs.googleapis.com",
    "jules.google",
    "jules.google.com",
    "idx.google.com",
    "idx.dev",
    "firebase.studio",
    "opal.withgoogle.com",
    "stitch.withgoogle.com",
    "deepmind.google",
    "deepmind.com",
    "ai.google",
    "ai.google.dev",
    "apis.google.com",
    "ogs.google.com",
    "one.google.com",
    "accounts.google.com",
    "myaccount.google.com",
    // Anthropic Claude
    "claude.ai",
    "claude.com",
    "anthropic.com",
    "claudeusercontent.com",
    "stytch.com",
    "launchdarkly.com",
    "honeycomb.io",
    // xAI Grok
    "grok.com",
    "x.ai",
    "grok.x.com",
    // Microsoft Copilot & Designer & Bing AI
    "copilot.microsoft.com",
    "copilot.cloud.microsoft",
    "sydney.bing.com",
    "edgeservices.bing.com",
    "bing.com",
    "bingapis.com",
    "designer.microsoft.com",
    "create.microsoft.com",
    // Perplexity, Poe, Mistral, Cohere, Meta AI, Character, HuggingFace, Inference Clouds
    "perplexity.ai",
    "poe.com",
    "quora.com",
    "quoracdn.net",
    "mistral.ai",
    "cohere.com",
    "cohere.ai",
    "meta.ai",
    "character.ai",
    "huggingface.co",
    "hf.co",
    "hf.space",
    "civitai.com",
    "openrouter.ai",
    "together.ai",
    "groq.com",
    "fireworks.ai",
    "replicate.com",
    "replicate.delivery",
    "fal.ai",
    "fal.run",
    "phind.com",
    "you.com",
    "pi.ai",
    "inflection.ai",
    "jasper.ai",
    "writesonic.com",
    "copy.ai",
    "deepl.com",
    "manus.im",
    "genspark.ai",
    "kimi.ai",
    "liner.com",
    // Coding IDEs & AI Agents
    "cursor.com",
    "cursor.sh",
    "cursorapi.com",
    "codeium.com",
    "windsurf.com",
    "windsurf.ai",
    "githubcopilot.com",
    "copilot-proxy.githubusercontent.com",
    "v0.dev",
    "v0.app",
    "bolt.new",
    "stackblitz.com",
    "lovable.dev",
    "lovable.app",
    "replit.com",
    "replit.dev",
    "cognition.ai",
    "devin.ai",
    "sourcegraph.com",
    "tabnine.com",
    "augmentcode.com",
    "zed.dev",
    "warp.dev",
    "trae.ai",
    "cline.bot",
    // Image, Audio, Voice & Video AI
    "midjourney.com",
    "niji.journey.com",
    "elevenlabs.io",
    "runwayml.com",
    "suno.com",
    "suno.ai",
    "udio.com",
    "lumalabs.ai",
    "leonardo.ai",
    "ideogram.ai",
    "recraft.ai",
    "blackforestlabs.ai",
    "flux1.ai",
    "krea.ai",
    "magnific.ai",
    "pika.art",
    "haiper.ai",
    "heygen.com",
    "synthesia.io",
    "descript.com",
    "murf.ai",
    "play.ht",
    "stability.ai",
    "clipdrop.co",
    "gamma.app",
    "tome.app",
    "napkin.ai",
];

/// 2. Games, Mobile Publishers, Console Networks & Anti-Cheats.
pub const SUPERCELL_DOMAINS: &[&str] = &[
    "supercell.com",
    "supercell.net",
    "supercellid.com",
    "supercellstore.com",
    "brawlstars.com",
    "brawlstarsgame.com",
    "clashroyale.com",
    "clashroyaleapp.com",
    "clashofclans.com",
    "clashmini.com",
    "squadbustersgame.com",
    "haydaygame.com",
    "boombeach.com",
];

pub const GAMES_DOMAINS: &[&str] = &[
    // Supercell (Brawl Stars, Clash Royale, Clash of Clans, Squad Busters, Hay Day)
    "supercell.com",
    "supercell.net",
    "supercellid.com",
    "supercellstore.com",
    "brawlstars.com",
    "brawlstarsgame.com",
    "clashroyale.com",
    "clashroyaleapp.com",
    "clashofclans.com",
    "clashmini.com",
    "squadbustersgame.com",
    "haydaygame.com",
    "boombeach.com",
    // Steam / Valve
    "steampowered.com",
    "steamcommunity.com",
    "steamstatic.com",
    "steamserver.net",
    "valvesoftware.com",
    // HoYoverse (Genshin Impact, Honkai: Star Rail, Zenless Zone Zero)
    "hoyoverse.com",
    "hoyolab.com",
    "mihoyo.com",
    "yuanshen.com",
    "starrails.com",
    "zenlesszonezero.com",
    // Mobile Shooters & RPGs (Standoff 2, PUBG Mobile, Kuro Games, GeForce NOW, Nintendo, PoE, Tarkov)
    "standoff2.com",
    "axlebolt.com",
    "pubgmobile.com",
    "krafton.com",
    "kurogames.com",
    "geforcenow.com",
    "nintendo.com",
    "nintendo.net",
    "warframe.com",
    "pathofexile.com",
    "escapefromtarkov.com",
    // Riot Games (Valorant, LoL, TFT, Wild Rift)
    "riotgames.com",
    "riotcdn.net",
    "leagueoflegends.com",
    "playvalorant.com",
    "pvp.net",
    "rgpub.io",
    // Xbox / Game Pass / Minecraft / Bethesda
    "xbox.com",
    "xboxlive.com",
    "xboxservices.com",
    "gamepass.com",
    "minecraft.net",
    "mojang.com",
    "minecraftservices.com",
    "bethesda.net",
    "forzamotorsport.net",
    // PlayStation Network
    "playstation.com",
    "playstation.net",
    "sonyentertainmentnetwork.com",
    // Epic Games / Fortnite / Rocket League / EasyAntiCheat
    "epicgames.com",
    "epicgames.dev",
    "fortnite.com",
    "unrealengine.com",
    "easyanticheat.net",
    "eac-cdn.com",
    "psyonix.com",
    "fallguys.com",
    // Electronic Arts / Blizzard / Activision / Ubisoft / Rockstar / 2K
    "ea.com",
    "origin.com",
    "tnt-ea.com",
    "apexlegends.com",
    "battle.net",
    "blizzard.com",
    "blzstatic.com",
    "activision.com",
    "callofduty.com",
    "ubisoft.com",
    "ubi.com",
    "uplay.com",
    "rockstargames.com",
    "2k.com",
    // Roblox, Chess, Esports, Mods, Niantic, VR
    "roblox.com",
    "rbxcdn.com",
    "roblox.qq.com",
    "faceit.com",
    "faceit-cdn.net",
    "esea.net",
    "chess.com",
    "chesscomfiles.com",
    "pokemongolive.com",
    "nianticlabs.com",
    "nianticproject.com",
    "vrchat.com",
    "rec.net",
    "nexusmods.com",
    "curseforge.com",
    "forgecdn.net",
    "modrinth.com",
    "itch.io",
    "gog.com",
    "humblebundle.com",
    "guildwars2.com",
    "elderscrollsonline.com",
    "plarium.com",
    "zynga.com",
    "rovio.com",
    "king.com",
    "scopely.com",
    "habby.com",
    "innersloth.com",
    "deadbydaylight.com",
    "bhvrdbd.com",
];

/// 3. Music, Audio Streaming & Podcasts.
pub const MUSIC_DOMAINS: &[&str] = &[
    // Spotify
    "spotify.com",
    "scdn.co",
    "spotifycdn.com",
    "pscdn.co",
    "spoti.fi",
    "byspotify.com",
    "spotifycharts.com",
    "spotifyforartists.com",
    "anchor.fm",
    // SoundCloud, Tidal, Deezer, Audible, Qobuz, Bandcamp, Radio
    "soundcloud.com",
    "sndcdn.com",
    "tidal.com",
    "wimpmusic.com",
    "deezer.com",
    "dzcdn.net",
    "audible.com",
    "audible.co.uk",
    "pandora.com",
    "qobuz.com",
    "bandcamp.com",
    "bcbits.com",
    "genius.com",
    "last.fm",
    "tunein.com",
    "iheart.com",
    "audiomack.com",
    "musixmatch.com",
    "shazam.com",
    "mixcloud.com",
    "pocketcasts.com",
];

/// 4. Social Networks, Messengers & Creator Platforms.
pub const SOCIAL_DOMAINS: &[&str] = &[
    // TikTok (global feed unlock) & CapCut
    "tiktok.com",
    "tiktokv.com",
    "tiktokv.us",
    "tiktokv.eu",
    "tiktokcdn.com",
    "tiktokcdn-us.com",
    "tiktokcdn-eu.com",
    "byteoversea.com",
    "ibytedtos.com",
    "ibyteimg.com",
    "ttwstatic.com",
    "musical.ly",
    "capcut.com",
    "capcutapi.com",
    // Meta (Instagram, Threads, Facebook, Messenger)
    "instagram.com",
    "cdninstagram.com",
    "ig.me",
    "threads.net",
    "threads.com",
    "facebook.com",
    "fbcdn.net",
    "fbsbx.com",
    "fb.com",
    "messenger.com",
    // X / Twitter & Bluesky
    "x.com",
    "twitter.com",
    "twimg.com",
    "t.co",
    "cms-twdigitalassets.com",
    "periscope.tv",
    "pscp.tv",
    "bsky.app",
    "bsky.social",
    "bsky.network",
    // Discord, LinkedIn, Patreon, Reddit, Medium, Pinterest, Snapchat, Signal, Viber
    "discord.com",
    "discordapp.com",
    "discordapp.net",
    "discord.gg",
    "discord.media",
    "discordcdn.com",
    "dis.gd",
    "linkedin.com",
    "licdn.com",
    "patreon.com",
    "patreonusercontent.com",
    "reddit.com",
    "redd.it",
    "redditmedia.com",
    "redditstatic.com",
    "medium.com",
    "substack.com",
    "pinterest.com",
    "pinimg.com",
    "snapchat.com",
    "sc-cdn.net",
    "viber.com",
    "signal.org",
    "whispersystems.org",
    "linktr.ee",
    "buymeacoffee.com",
    "ko-fi.com",
    "tumblr.com",
    "9gag.com",
    "imgur.com",
    "deviantart.com",
    "artstation.com",
    "wattpad.com",
    "goodreads.com",
    "archiveofourown.org",
];

/// 5. Productivity, Design, Cloud Dev & Hardware Vendor Downloads.
pub const WORK_DEV_DOMAINS: &[&str] = &[
    // Productivity, Workspace & Design
    "notion.so",
    "notion.com",
    "notion-static.com",
    "notion.site",
    "canva.com",
    "canva.cn",
    "canva-static.com",
    "figma.com",
    "miro.com",
    "atlassian.com",
    "atlassian.net",
    "jira.com",
    "trello.com",
    "bitbucket.org",
    "asana.com",
    "clickup.com",
    "monday.com",
    "linear.app",
    "airtable.com",
    "coda.io",
    "obsidian.md",
    "evernote.com",
    "todoist.com",
    "slack.com",
    "slack-edge.com",
    "zoom.us",
    "zoom.com",
    "loom.com",
    "calendly.com",
    "typeform.com",
    "surveymonkey.com",
    "grammarly.com",
    "grammarly.io",
    "coursera.org",
    "udemy.com",
    "edx.org",
    "duolingo.com",
    "quizlet.com",
    "kahoot.it",
    "kahoot.com",
    "scribd.com",
    "slideshare.net",
    "dropbox.com",
    "webflow.com",
    "framer.com",
    // Developer Tools, Registries, Cloud & Databases
    "jetbrains.com",
    "jetbrains.ai",
    "jetbrains.space",
    "grazie.ai",
    "kotlinlang.org",
    "docker.com",
    "docker.io",
    "hashicorp.com",
    "terraform.io",
    "vagrantup.com",
    "postman.com",
    "getpostman.com",
    "insomnia.rest",
    "sentry.io",
    "datadoghq.com",
    "newrelic.com",
    "grafana.com",
    "splunk.com",
    "vercel.com",
    "vercel.app",
    "netlify.com",
    "netlify.app",
    "render.com",
    "railway.app",
    "fly.io",
    "supabase.com",
    "supabase.co",
    "planetscale.com",
    "neon.tech",
    "mongodb.com",
    "elastic.co",
    "digitalocean.com",
    "heroku.com",
    "kaggle.com",
    "anaconda.com",
    "anaconda.org",
    "gradle.org",
    "sonatype.com",
    "jfrog.io",
    // Hardware Vendors & Enterprise Software (GeoIP-blocked driver/BIOS/SDK downloads in RU)
    "intel.com",
    "amd.com",
    "nvidia.com",
    "nvidiagrid.net",
    "geforce.com",
    "dell.com",
    "dellcdn.com",
    "hp.com",
    "lenovo.com",
    "asus.com",
    "msi.com",
    "gigabyte.com",
    "acer.com",
    "cisco.com",
    "broadcom.com",
    "vmware.com",
    "oracle.com",
    "java.com",
    "redhat.com",
    "suse.com",
    "adobe.com",
    "adobelogin.com",
    "adobe.io",
    "creativecloud.com",
    "behance.net",
    "photoshop.com",
    "autodesk.com",
    "unity.com",
    "unity3d.com",
    "mathworks.com",
    "teamviewer.com",
    "malwarebytes.com",
    "avast.com",
    "avg.com",
    "ccleaner.com",
    "bitwarden.com",
    "1password.com",
    "dashlane.com",
    "stripe.com",
    "stripe.network",
    "paypal.com",
    "wise.com",
    "revolut.com",
];

/// 6. Foreign Movies, Series & Anime Platforms (OFF by default in Selective mode).
pub const CINEMA_DOMAINS: &[&str] = &[
    "netflix.com",
    "nflxvideo.net",
    "nflximg.net",
    "nflxext.com",
    "nflxso.net",
    "crunchyroll.com",
    "vrv.co",
    "disneyplus.com",
    "bamgrid.com",
    "dssott.com",
    "max.com",
    "hbomax.com",
    "hulu.com",
    "hulustream.com",
    "primevideo.com",
    "aiv-cdn.net",
    "peacocktv.com",
    "paramountplus.com",
    "plex.tv",
    "pluto.tv",
    "dazn.com",
    "mubi.com",
    "curiositystream.com",
    "myanimelist.net",
    "anilist.co",
    "imdb.com",
    "rottentomatoes.com",
    "letterboxd.com",
];

/// 7. Video Hostings & Live Streams — YouTube, Twitch, Kick (OFF by default in
/// Selective mode because routing YouTube/Twitch via foreign Smart DNS disables
/// Russia's ad-free monetization block and re-enables video/stream ads).
pub const VIDEO_STREAMS_DOMAINS: &[&str] = &[
    "youtube.com",
    "youtu.be",
    "googlevideo.com",
    "ytimg.com",
    "ggpht.com",
    "youtubei.googleapis.com",
    "youtube.googleapis.com",
    "youtube-nocookie.com",
    "youtubekids.com",
    "youtubemusic.com",
    "withyoutube.com",
    "twitch.tv",
    "ttvnw.net",
    "jtvnw.net",
    "twitchcdn.net",
    "ext-twitch.tv",
    "kick.com",
    "vimeo.com",
    "vimeocdn.com",
    "dailymotion.com",
    "dmcdn.net",
    "rumble.com",
];

static SUFFIX_INDEX: OnceLock<HashMap<&'static str, DnsCategory>> = OnceLock::new();

fn suffix_index() -> &'static HashMap<&'static str, DnsCategory> {
    SUFFIX_INDEX.get_or_init(|| {
        let mut map = HashMap::with_capacity(512);
        let tables: &[(DnsCategory, &[&'static str])] = &[
            (DnsCategory::Ai, AI_DOMAINS),
            (DnsCategory::Games, GAMES_DOMAINS),
            (DnsCategory::Music, MUSIC_DOMAINS),
            (DnsCategory::Social, SOCIAL_DOMAINS),
            (DnsCategory::WorkDev, WORK_DEV_DOMAINS),
            (DnsCategory::Cinema, CINEMA_DOMAINS),
            (DnsCategory::VideoStreams, VIDEO_STREAMS_DOMAINS),
        ];
        for (cat, list) in tables {
            for &domain in *list {
                map.insert(domain, *cat);
            }
        }
        map
    })
}

/// Finds the owning `DnsCategory` of `qname` using longest-suffix label walking.
/// For example:
/// - `youtubei.googleapis.com` -> `Some(VideoStreams)`
/// - `robinfrontend-pa.googleapis.com` -> `Some(Ai)`
/// - `grok.x.com` -> `Some(Ai)` while `api.x.com` -> `Some(Social)`
pub fn classify_domain(qname: &str) -> Option<DnsCategory> {
    let clean = qname.trim_end_matches('.').to_ascii_lowercase();
    if clean.is_empty() {
        return None;
    }
    let idx = suffix_index();
    let mut slice = clean.as_str();
    loop {
        if let Some(&cat) = idx.get(slice) {
            return Some(cat);
        }
        match slice.find('.') {
            Some(dot_pos) => slice = &slice[dot_pos + 1..],
            None => return None,
        }
    }
}

pub fn total_catalog_domain_count() -> usize {
    suffix_index().len()
}

static SUPERCELL_SET: OnceLock<HashSet<&'static str>> = OnceLock::new();

pub fn is_supercell_domain(qname: &str) -> bool {
    let clean = qname.trim_end_matches('.').to_ascii_lowercase();
    if clean.is_empty() {
        return false;
    }
    let set = SUPERCELL_SET.get_or_init(|| SUPERCELL_DOMAINS.iter().copied().collect());
    let mut slice = clean.as_str();
    loop {
        if set.contains(slice) {
            return true;
        }
        match slice.find('.') {
            Some(dot_pos) => slice = &slice[dot_pos + 1..],
            None => return false,
        }
    }
}
