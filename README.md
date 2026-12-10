# MultiMovies Android App (v2.7 Native + Liquid Glass)

A native Android movie & series streaming app powered by `https://m1.multimovies.bar` and `https://movienation.bond` (switchable sources + editable MovieNation mirror URL, direct streaming without downloading via BollyDrive R2 & Instant HD players) with an Apple Liquid Glass UI, AGSL refracting bottom navigator, and automatic in-app GitHub Releases updater.

## Native Architecture

- **Liquid Glass Navigation & Style** ([LiquidGlassEngine.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/LiquidGlassEngine.java), [GlassBackdropHost.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/GlassBackdropHost.java), [LiquidGlassNavigator.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/LiquidGlassNavigator.java), [SwipeTabPager.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/SwipeTabPager.java)):
  - Real-time `RenderNode` backdrop sampling (`API 31+`) + AGSL `RuntimeShader` edge refraction, dispersion, and blur (`API 33+`) on the floating bottom Liquid Glass Navigator dock, with smooth spring-physics traveling refracting lens pill (`HOME`, `EXPLORE`, `SEARCH`, `LIBRARY`) and horizontal swipe-between-tabs support.
  - Glass styling belongs strictly to the navigation/control layer (dock, pills, chips, hero/detail controls, player HUD) following [`haider-nawaz/liquid-glass-skill`](https://github.com/haider-nawaz/liquid-glass-skill), keeping poster grids and text crisp.
  - Clean text-only `MultiMovies` wordmark floating over the Home hero artwork (no top bar container).
- **Screens**:
  - **Home** ([HomeTabView.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/HomeTabView.java)): Hero carousel, networks, Continue Watching, personalized picks (`/api/discover`), shelves, latest episodes, Top 10 Movies/Shows.
  - **Explore** ([ExploreTabView.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/ExploreTabView.java)): Genres, providers, collections, sort filters, and paginated poster grid.
  - **Search** ([SearchTabView.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/SearchTabView.java)): Debounced live search (`/api/search` and MovieNation search), smart suggestions, and `Surprise Me`.
  - **Detail & Library** ([DetailActivity.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/DetailActivity.java), [LibraryTabView.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/LibraryTabView.java)): Metadata, trailers, servers, seasons & episodes, Watchlist/Favorites/History/Playlists, cloud sync (`/api/user/*`), and **Updates** tab.
- **In-App Pushed Updates** ([UpdateManager.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/update/UpdateManager.java), [ApkFileProvider.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/update/ApkFileProvider.java), [UpdateDialog.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/ui/UpdateDialog.java)):
  - Checks GitHub Releases (`munnighosh965-droid/multimovies`) on startup and automatically pops up a Liquid Glass update dialog when a newer release APK is pushed, plus manual check/install inside **Library → Updates**.
- **Ad-Free Fullscreen Player** ([PlayerActivity.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/player/PlayerActivity.java), [AdBlocker.java](file:///data/user/0/ai.antigem/files/home/projects/multimovies/src/com/multimovies/app/player/AdBlocker.java)):
  - Loads server streams directly inside an isolated, ad-blocked fullscreen embed player with HTML5 custom-view fullscreen support (`onShowCustomView` / `onHideCustomView`), auto-hiding top server/episode bar (revealable by swiping down from the top edge), HTML pre-sanitization (stripping `HDVBPlayer` VAST `rek`, `_clickEventUrlFo` trackers, `jwplayer` VAST ads, and back-button redirects), off-site popup navigation locking, and host blocking (`adsboosters.xyz`, `agl002.online`, `seenproof.com`, `statsfilm.com`, `manivaemeus.com`, `goodpics.net`, etc.).

## Build

```sh
./build.sh
```

Signed APK output: `MultiMovies.apk` (`com.multimovies.app`, `versionCode 10`, `versionName 2.7`), signed with `release.keystore`.
