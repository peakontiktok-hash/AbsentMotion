# Privacy policy

AbsentMotion is a free, open-source video and motion graphics editor for Android, iPhone, iPad, Windows, Mac and Linux. It does not collect, store or share personal
data. There is no account, no advertising, no analytics and no tracking.

## Your projects and media

Projects, imported pictures, videos and audio, and everything you export stay on your device. The photo, video and audio
permissions let the app show your library and use the files you pick, on the device. Nothing is uploaded.

The camera and microphone permissions are used only by the in-app camera, while it is open, to take the photos and
videos you add to a project, and the camera to scan the code in Send between devices. Recordings are saved on the device. Backups of your projects are written to
`Documents/AbsentMotion` on the device and stay there.

While an export runs, the app shows its progress in a notification, so the export can continue when you switch to another app.
On Android 13 and newer it asks for the notification permission at the first export; exports work the same if you say no.

If the app closes unexpectedly, it keeps a crash log in its own storage on the device: when it happened, the reason in one sentence,
the app and Android versions, the phone model, what you were doing and the technical error. Only the last 20 are kept, they are not
included in phone backups and they are never sent anywhere; you can read or copy them in Settings under Crash logs.

## When the app uses the internet

The app asks for the internet permission for these things only:

- **Fonts.** When you pick one of the downloadable fonts, the app downloads it from Google Fonts (`fonts.googleapis.com`, `fonts.gstatic.com`).
  Google receives the request for that font and your IP address, as for any web request.
  Searching fonts loads the list of Google Fonts families from `fonts.google.com` (kept for 7 days); the search runs on the device and nothing you type is sent.
  The list **Open fonts** and its fonts come from GitHub (`raw.githubusercontent.com`). If you search DaFont in the app, your search words go to `dafont.com`, and a font you add is downloaded from there.
- **3D Catalog.** When you open the 3D Catalog, the app loads a list of free models from Icosa Gallery (`api.icosa.gallery`) and their pictures from its storage (`s3.us-east-005.backblazeb2.com`). What you type in its search goes to `api.icosa.gallery`, and a model you add is downloaded from that storage. Both see your IP address, as for any web request.
- **SFX Library.** When you open the SFX Library, the app loads a list of sounds from MyInstants (`www.myinstants.com`). What you type in its search, and the sounds you play or add, are requested from that site. It sees your IP address, as for any web request.
- **Overlay library.** When you open it, a topic such as "light leak" or what you type goes to the Internet Archive (`archive.org`), and pictures and clips are loaded from there. If you paste a Pexels key, searches, pictures and clips go to Pexels (`api.pexels.com`, `images.pexels.com`, `videos.pexels.com`) instead, with that key. The key is stored on this device only.
- **Pinterest Import.** When you open it, a topic picked by the app goes to Pinterest to fill the page; after that, what you type or the topic you tap goes to Pinterest (`www.pinterest.com`, and `pin.it` for short links), without an account or cookies, and pictures and videos are loaded from its storage (`i.pinimg.com`, `v1.pinimg.com`, `v2.pinimg.com`, `v.pinimg.com`). Pinterest sees your IP address, as for any web request.
- **Font Importer.** It opens the same DaFont page as the font browser and loads the same data from `www.dafont.com` and `dl.dafont.com`.
- **Auto captions.** The first time you generate captions, the app tells you the size of the speech model (about 264 MB, or about 874 MB for Higher precision) and
  downloads it from Hugging Face (`huggingface.co`). The optional model for Burmese captions (about 75 MB) comes from GitHub (`github.com`)
  instead. Speech recognition itself runs on the device.
- **AI Enhance, AI Smooth, Reduce Noise, Split Voice and Music, Split into layers and Depth Map.** The first time you use one of them, the app tells you the size of the model it needs (about 1 to
  50 MB) and downloads it from GitHub (`github.com` and `raw.githubusercontent.com`). The AI work itself runs on the device.
- **Background removal.** The first time you remove a background, the app tells you the size of the model (about 17 MB for Standard, about 62 MB for AI background removal 2.0, about 88 MB for Anime and drawings) and downloads it once from GitHub. The cut-out itself runs on the device.
- **Remove Object.** The first time you use it, the app tells you the size of the model it needs (about 15 MB Light or 98 MB Strong) and
  downloads it from GitHub (`github.com`). Removing the object runs on the device.
- **Custom tools.** A custom tool you add can only use the internet if it lists the addresses it connects to; the app shows them before you add the tool. If a tool brings its own AI model, the app shows the model's name, size, host and licence and asks you before it downloads it once from that host. The model runs on the device.
- **Backup to your own server.** Only if you enter the address of a WebDAV server and tap Upload, the app sends that backup to your server.
- **Community.** When you open the Community tab, the app loads the list of shared presets and bundles and their pictures from GitHub (`raw.githubusercontent.com`); to draw a preset's picture it downloads that preset file, and when you tap Add it downloads the item. Nothing is uploaded, and GitHub sees your IP address, as for any web request.
- **Video Downloader.** Only if you use Tools > Video Downloader: the first time, the app downloads its add-on (about 25 MB): Python from `python.org` and yt-dlp from GitHub (`github.com`, served from `objects.githubusercontent.com` or `release-assets.githubusercontent.com`). On iPhone and iPad Python is part of the app, so only yt-dlp (about 3 MB) is downloaded, and on computers only the yt-dlp program from GitHub. While the add-on is installed, it asks GitHub at most once a day whether there is a newer yt-dlp and downloads it if there is. When you paste a link, the add-on contacts that website (for example YouTube, Instagram or TikTok) to read the video's details and download the parts you choose, the same as a web browser would; the files are saved on the device.
- **Links you give the app.** When you paste or drop an `https` link to a picture or video, or use Import project from link, the app downloads that file from the address you gave, following its redirects to other addresses. That site sees your IP address, as for any web request.
- **Update check.** While "Check for a new version each time the app opens" is on (the app asks you once, on its first screens or at the first start after an update, and the switch is also in Settings), and when you tap Check for Update, the app makes one normal HTTPS request to GitHub (`api.github.com`) to read the latest version number. While the switch is on, the app also reads the project's README from `api.github.com` once each time it opens, to keep the Discord and feedback links up to date. With Community effect packs added, it also checks GitHub (`raw.githubusercontent.com`) once a day for changes to those packs. Nothing else is sent, and GitHub sees your IP address, as for any web request. Only if a newer version is shown and you tap Download update, the app downloads that version's app file (about 60 MB) from the GitHub release (`github.com`, which serves it from `release-assets.githubusercontent.com` or `objects.githubusercontent.com`), and for older releases its `SHA256SUMS.txt`; it is installed only after you confirm it in Android's installer.

**Discord status.** On a computer, while "Show in Discord status" is on, the app tells the Discord app on the same computer that AbsentMotion is open, so Discord can show the AbsentMotion logo. No project or file details are included, and AbsentMotion itself sends nothing over the internet for this.

**Send between devices** moves a project straight from one of your devices to another over your own Wi-Fi, only while you use it. The two devices connect to each other directly on the local network, nothing goes through the internet, and the transfer is encrypted with a one-time key from the QR code.

**Edit from phone** connects your computer and your phone directly over your own Wi-Fi while you use it. The connection is encrypted and starts only after you scanned or typed the code from the computer.

**AI apps on a computer.** Only if you turn on **Let AI apps edit projects (MCP)**, AI apps on the same computer can open and change your projects. What such an app sends to its own provider is up to that app.

Nothing else is sent anywhere. Text to speech uses the voices already installed on your device and works offline.

## Children

The app is not directed at children and collects nothing from anyone.

## Changes and contact

If this policy changes, the new text appears in this file with the release that changes it. Questions can be asked through
the issues page of the repository: https://github.com/Comett1225/AbsentMotion/issues

## Assistant, copy a look and edit together

The look maker, Color match and Copy a look run on the device. The assistant is an AI and needs the internet. Nothing is sent before you press Start in it. After that, each message sends your text, the list of layers with their names, times and effects, results of its tools, and up to four small still pictures of your project or a picture you attach, over an encrypted connection. They go to the app's own server on Cloudflare and are read by an AI model that runs there. The server stores no messages and no pictures. To share the free daily amount fairly it keeps one counter under a hashed network address and deletes it after 24 hours, and a running total for everyone so the app can show how much is left. Email addresses, phone numbers, card numbers and passwords in your message are masked on the device first. If you enter your own Gemini key, messages can also go to Google (`generativelanguage.googleapis.com`), under Google's terms; with a free key, Google may use them to improve its products. Keys stay on the device. Videos and sound files are never sent.

**ElevenLabs voices.** If you enter your own ElevenLabs key, the text you type for speech and your voice choice go to ElevenLabs (`api.elevenlabs.io`), and voice samples are loaded from there.

Edit together sends the project, its media, cursors and chat to the other people in the session through the server address you entered. All of it is encrypted on the device, and the server has no key. The server sees how many people are connected, sizes, times and network addresses. It stores nothing. Chat messages are kept in memory only and are wiped on every device when the session ends. A guest's copy of the project is deleted when they close it, unless the host allowed copies. Anyone in a session can still take screenshots.

The character rig, Photo to 3D and Style transfer run on the device after a one-time model download. The link to the free layer maker opens another website, where you decide yourself what to upload.

**Absent QR.** Only when you press Make the QR code, the project and the files and fonts in it are encrypted on the device and placed on the server. The key is only in the QR code and link and is never sent to the server, so the server cannot read the project. It sees the size, the time and a hashed network address used to limit misuse. The package is deleted after the time you choose (1, 7 or 30 days) or at once with Delete it from the server. Anyone who has the whole code or link can open the project.

**Community colors.** Opening the shared colors loads the list from the server. Publishing one sends its name, the author name you type and the effect settings, never your pictures or project. Everyone can see them. You can delete your own from the device you published with. Likes and reports are counted under a hashed network address.
