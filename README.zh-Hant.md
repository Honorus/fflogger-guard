<h1 align="center">Instagram Logger Guard</h1>

<p align="center">
  <a href="README.md"><img src="https://img.shields.io/badge/%D0%A0%D1%83%D1%81%D1%81%D0%BA%D0%B8%D0%B9-56616D?style=flat" alt="Русский"></a>
  <a href="README.en.md"><img src="https://img.shields.io/badge/English-56616D?style=flat" alt="English"></a>
  <a href="README.zh-Hant.md"><img src="https://img.shields.io/badge/%E7%B9%81%E9%AB%94%E4%B8%AD%E6%96%87-397565?style=flat" alt="繁體中文"></a>
</p>

<p align="center">
  <a href="https://github.com/Honorus/fflogger-guard/releases/latest"><img src="https://img.shields.io/github/v/release/Honorus/fflogger-guard?color=397565&amp;style=flat&amp;label=%E7%89%88%E6%9C%AC" alt="版本"></a>
  <a href="https://github.com/Honorus/fflogger-guard/releases"><img src="https://img.shields.io/github/downloads/Honorus/fflogger-guard/total?color=397565&amp;style=flat&amp;label=%E4%B8%8B%E8%BC%89%E6%AC%A1%E6%95%B8" alt="下載次數"></a>
</p>

## 問題

Instagram 會將分析事件儲存在本機資料庫 `FFLogger.sql` 中。若累積的事件無法送出，即使應用程式已切換至背景，FFLogger 仍可能繼續處理佇列。

在一次觀測中，Instagram 的背景程序占用了 **單一 CPU 核心的 44%**，並在 **24 秒內從儲存裝置讀取了 625 MiB**。`fflogger_worker` 執行緒約占應用程式累計 CPU 時間的 95%。

## 運作原理

模組採用兩種彼此獨立的封鎖機制。

- **新事件。** 攔截對 `FFSingletonJNILogger` 的呼叫，防止 Java 層將新事件傳遞給原生處理常式。
- **重試上傳。** 透過 `setNetworkAvailable(false)` 向 FFLogger 回報網路狀態，防止 FFLogger 再次嘗試上傳累積的事件。Instagram 本身的網際網路連線不受影響。

兩種機制預設皆已啟用。

## 測試結果

同時啟用兩種機制後，Instagram 在背景執行時的 CPU 使用率下降了 **33–43%**，`fflogger_worker` 執行緒也停止了重複讀取資料的操作。

| 指標 | 未使用模組 | 僅封鎖寫入 | 同時啟用兩種機制 |
|---|---:|---:|---:|
| Instagram CPU 使用率¹ | 1.20% | 1.10–1.11% | **0.69–0.80%** |
| `fflogger_worker` CPU 時間 | 0.29 秒 | 0.68–0.71 秒 | **0 秒** |
| `fflogger_worker` 讀取呼叫次數 | 29,378 | 73,445 | **0** |
| 執行緒讀取的資料量（含快取） | 114.8 MiB | 286.9 MiB | **0 B** |
| 整個程序從儲存裝置讀取的資料量 | 11.93 MiB | 0.85–1.43 MiB | **0.20–1.21 MiB** |

¹ 單一 CPU 核心的平均使用率。

## 相容性

Instagram 451.0.0.53.80 – 460.0.0.12.74

模組會根據 FFLogger 的方法簽章判斷相容性，因此預期也能支援後續版本的 Instagram。

## 螢幕截圖

<p align="center">
  <img src="screenshots/zh-Hant/settings.png" width="39%" alt="封鎖設定">
  &nbsp;
  <img src="screenshots/zh-Hant/database.png" width="39%" alt="記錄資料庫檔案">
</p>

## GitHub 星號數變化

<a href="https://www.star-history.com/?repos=honorus%2Ffflogger-guard&amp;type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=honorus%2Ffflogger-guard&amp;type=Date&amp;theme=dark">
    <img src="https://api.star-history.com/svg?repos=honorus%2Ffflogger-guard&amp;type=Date" alt="GitHub 星號數變化">
  </picture>
</a>
