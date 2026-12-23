<h1 align="center">Instagram Logger Guard</h1>

<p align="center">
  <a href="README.md"><img src="https://img.shields.io/badge/%D0%A0%D1%83%D1%81%D1%81%D0%BA%D0%B8%D0%B9-56616D?style=flat" alt="Русский"></a>
  <a href="README.en.md"><img src="https://img.shields.io/badge/English-397565?style=flat" alt="English"></a>
  <a href="README.zh-Hant.md"><img src="https://img.shields.io/badge/%E7%B9%81%E9%AB%94%E4%B8%AD%E6%96%87-56616D?style=flat" alt="繁體中文"></a>
</p>

<p align="center">
  <a href="https://github.com/Honorus/fflogger-guard/releases/latest"><img src="https://img.shields.io/github/v/release/Honorus/fflogger-guard?color=397565&amp;style=flat&amp;label=Version" alt="Version"></a>
  <a href="https://github.com/Honorus/fflogger-guard/releases"><img src="https://img.shields.io/github/downloads/Honorus/fflogger-guard/total?color=397565&amp;style=flat&amp;label=Downloads" alt="Downloads"></a>
</p>

## The problem

Instagram stores analytics events in the local database `FFLogger.sql`. If the accumulated events cannot be sent, FFLogger may continue processing the queue even after the app moves to the background.

In one observation, Instagram’s background process used **44% of one CPU core** and read **625 MiB from storage in 24 seconds**. The `fflogger_worker` thread accounted for about 95% of the app’s cumulative CPU time.

## How it works

The module uses two independent blocking mechanisms.

- **New events.** The module intercepts calls to `FFSingletonJNILogger` to prevent Java code from passing new events to the native handler.
- **Upload retries.** The module passes `setNetworkAvailable(false)` to FFLogger to prevent further attempts to upload accumulated events. Instagram’s own internet connection remains intact.

Both mechanisms are enabled by default.

## Test results

With both mechanisms enabled, Instagram’s background CPU usage dropped by **33–43%**, and the `fflogger_worker` thread stopped reading data repeatedly.

| Metric | Without the module | Write blocking only | Both mechanisms |
|---|---:|---:|---:|
| Instagram CPU usage¹ | 1.20% | 1.10–1.11% | **0.69–0.80%** |
| `fflogger_worker` CPU time | 0.29 s | 0.68–0.71 s | **0 s** |
| `fflogger_worker` read calls | 29,378 | 73,445 | **0** |
| Data read by the thread, including cache hits | 114.8 MiB | 286.9 MiB | **0 B** |
| Data read from storage by the entire process | 11.93 MiB | 0.85–1.43 MiB | **0.20–1.21 MiB** |

¹ Average utilization of one CPU core.

## Compatibility

Instagram 451.0.0.53.80 – 460.0.0.12.74

The module determines compatibility based on FFLogger method signatures, so it is expected to support future versions of Instagram.

## Screenshots

<p align="center">
  <img src="screenshots/en/settings.png" width="39%" alt="Blocking settings">
  &nbsp;
  <img src="screenshots/en/database.png" width="39%" alt="Log database files">
</p>

## GitHub star history

<a href="https://www.star-history.com/?repos=honorus%2Ffflogger-guard&amp;type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=honorus%2Ffflogger-guard&amp;type=Date&amp;theme=dark">
    <img src="https://api.star-history.com/svg?repos=honorus%2Ffflogger-guard&amp;type=Date" alt="GitHub star history">
  </picture>
</a>
