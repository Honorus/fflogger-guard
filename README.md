<h1 align="center">Instagram Logger Guard</h1>

<p align="center">
  <a href="README.md"><img src="https://img.shields.io/badge/%D0%A0%D1%83%D1%81%D1%81%D0%BA%D0%B8%D0%B9-397565?style=flat" alt="Русский"></a>
  <a href="README.en.md"><img src="https://img.shields.io/badge/English-56616D?style=flat" alt="English"></a>
  <a href="README.zh-Hant.md"><img src="https://img.shields.io/badge/%E7%B9%81%E9%AB%94%E4%B8%AD%E6%96%87-56616D?style=flat" alt="繁體中文"></a>
</p>

<p align="center">
  <a href="https://github.com/Honorus/fflogger-guard/releases/latest"><img src="https://img.shields.io/github/v/release/Honorus/fflogger-guard?color=397565&amp;style=flat&amp;label=%D0%92%D0%B5%D1%80%D1%81%D0%B8%D1%8F" alt="Версия"></a>
  <a href="https://github.com/Honorus/fflogger-guard/releases"><img src="https://img.shields.io/github/downloads/Honorus/fflogger-guard/total?color=397565&amp;style=flat&amp;label=%D0%A1%D0%BA%D0%B0%D1%87%D0%B8%D0%B2%D0%B0%D0%BD%D0%B8%D0%B9" alt="Скачиваний"></a>
</p>

## Проблема

Instagram сохраняет события аналитики в локальной базе данных `FFLogger.sql`. Если отправить накопленные события не удаётся, FFLogger может продолжать обработку очереди даже после сворачивания приложения.

В одном из наблюдений фоновый процесс Instagram занимал **44% одного ядра процессора** и прочитал **625 МиБ с накопителя за 24 секунды**. На поток `fflogger_worker` приходилось около 95% накопленного процессорного времени приложения.

## Принцип работы

Модуль использует два независимых механизма блокировки.

- **Новые события.** Перехватывает вызовы `FFSingletonJNILogger`, предотвращая передачу новых событий из Java в нативный обработчик.
- **Повторные отправки.** Передаёт FFLogger состояние `setNetworkAvailable(false)`, предотвращая повторные попытки отправки накопленных событий. Интернет-соединение самого Instagram сохраняется.

Оба механизма включены по умолчанию.

## Результаты тестирования

При использовании обоих механизмов фоновая нагрузка Instagram на процессор снизилась на **33–43%**, а повторные чтения данных потоком `fflogger_worker` прекратились.

| Показатель | Без модуля | Только блокировка записи | Оба механизма |
|---|---:|---:|---:|
| Загрузка CPU Instagram¹ | 1,20% | 1,10–1,11% | **0,69–0,80%** |
| Время CPU `fflogger_worker` | 0,29 с | 0,68–0,71 с | **0 с** |
| Вызовы чтения `fflogger_worker` | 29 378 | 73 445 | **0** |
| Объём чтения потока, включая кеш | 114,8 МиБ | 286,9 МиБ | **0 Б** |
| Чтение с накопителя всем процессом | 11,93 МиБ | 0,85–1,43 МиБ | **0,20–1,21 МиБ** |

¹ Средняя загрузка одного ядра процессора.

## Совместимость

Instagram 451.0.0.53.80 – 460.0.0.12.74

Модуль определяет совместимость по сигнатурам методов FFLogger, поэтому ожидается поддержка последующих версий Instagram.

## Скриншоты

<p align="center">
  <img src="screenshots/ru/settings.png" width="39%" alt="Настройки блокировки">
  &nbsp;
  <img src="screenshots/ru/database.png" width="39%" alt="Файлы базы логов">
</p>

## История звёзд на GitHub

<a href="https://www.star-history.com/?repos=honorus%2Ffflogger-guard&amp;type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=honorus%2Ffflogger-guard&amp;type=Date&amp;theme=dark">
    <img src="https://api.star-history.com/svg?repos=honorus%2Ffflogger-guard&amp;type=Date" alt="История звёзд на GitHub">
  </picture>
</a>
