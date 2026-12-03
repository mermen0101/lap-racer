<img src="icon.png" width="128" align="right" alt="">

# Lap Race

Клиентский мод для Minecraft (Fabric): гонки на лодках с кругами, позициями, секторами и HUD в стиле автосимуляторов.

> ⚠️ **Альфа-версия.** Мод в ранней разработке: будут баги и недоделки. Если что-то сломалось, напиши в [Issues](https://github.com/mermen0101/lap-racer/issues).

> ⚠️ **Нужен мир с трассами.** Встроенные трассы route1–route6, пит-лейны и боксы привязаны к координатам одного мира. В другом мире мод будет работать некорректно: не найдёт трассу, будет неверно считать круги и питы. Скачай мир: [LapRace-tracks-world.zip](https://github.com/mermen0101/lap-racer/releases/tag/world-1).

*English below.*

## Что умеет

- **Круги и время:** счёт кругов, время круга и секторов, личные рекорды, таблица позиций с отставанием от лидера.
- **HUD как в автосимах:** спидометр, педали, центральный дисплей со страницами, всплывающие сектора и лучший круг. Может заменить панель мода Boat HUD.
- **Гонки:** локальные гонки на N кругов, старт отсчётом или стартовыми огнями, финиш, результаты.
- **Трассы route1–route6** уже в моде, свои можно записать.
- **Пит-стопы:** пит-лейн с ограничением скорости, топливо, выбор бокса, автоматический заезд в бокс.
- **Болид:** лодка выглядит как болид F1 (или машина безопасности), есть ливреи, гараж и своя ливрея из PNG.
- **Подсказки:** гоночная линия и «призрак» лучшего круга.
- **Звук:** двигатель V8 с турбиной.
- **Онлайн (по согласию):** круги и позиция отправляются на сервер Lap Race (сайт с таблицами и живой картой), гонки и турниры проводит сервер.

## Установка

1. Поставь **Minecraft 26.3** с загрузчиком **[Fabric](https://fabricmc.net/use/)** (0.19.5 или новее) и **Java 25**.
2. Положи в папку `mods`:
   - **[Fabric API](https://modrinth.com/mod/fabric-api)** (обязательно);
   - сам мод `laprace-<версия>.jar`.
3. Скачай [мир с трассами](https://github.com/mermen0101/lap-racer/releases/tag/world-1) и распакуй архив в папку `saves` (рядом с `mods`). В списке миров он называется **Lap Race tracks**.
4. Запусти игру и зайди в этот мир.

По желанию, если хочешь:
- [Mod Menu](https://modrinth.com/mod/modmenu): окно настроек мода из меню модов;
- [Boat HUD](https://modrinth.com/mod/boathud): Lap Race может заменить его панель своей;
- [AlinLib](https://modrinth.com/mod/alinlib): уведомления в виде всплывающих карточек;
- [Simple Voice Chat](https://modrinth.com/mod/simple-voice-chat): радио с пит-стеной.

Мод клиентский: на сервер Minecraft его ставить не нужно.

## Данные и онлайн

Онлайн выключен, пока ты не согласишься: при первом заходе в мир мод спрашивает. До ответа и при отказе мод ничего никуда не отправляет. Согласие можно отозвать в любой момент: настройки мода → **Онлайн**.

С согласием мод подключается к серверу автора мода `pplracing.duckdns.org` (не к серверу PepeLand). Вход через сессию Mojang, как на обычный сервер Minecraft: пароль и токен на сервер Lap Race не передаются.

**Передаются, но не сохраняются:** IP-адрес, время и частота запросов, заголовки сетевых запросов (часть любого подключения).

**Передаются, обрабатываются и сохраняются:**
- ник и UUID Minecraft, версия мода и проверка его кода;
- на трассе и рядом с ней, 10 раз в секунду: позиция, направление, скорость, газ, тормоз, обороты, передача, топливо, пит-лейн;
- круги: время, сектора, трасса, тип заезда; выбранные двигатель и ливрея, загруженные картинки ливрей;
- номер мира и адрес Minecraft-сервера, на котором ты играешь.

Зачем: другие игроки, радар, пит-стопщик и гонки в реальном времени; рекорды и разбор своих заездов на сайте; проверка честности кругов. Доступ только у автора мода, третьим лицам данные не передаются. Хранятся бессрочно.

Другие внешние сервисы: только сервер сессий Mojang (вход). При отказе недоступны гонки на сервере, рекорды, сайт, ливреи и машины других игроков; всё остальное работает.

## Онлайн и прокси (важно для игроков из России)

Онлайн-функции ходят на сервер Lap Race. Из России соединение с ним часто обрывается провайдером.
Если онлайн не работает, открой настройки мода → **Прокси**:

- **Системный:** если VPN-приложение включено в режиме «системный прокси»;
- **Свой адрес:** впиши `хост:порт` HTTP-прокси, например `127.0.0.1:10809` (локальный порт VPN-приложения). SOCKS не подойдёт.

Сама игра (сервер Minecraft) от этой настройки не зависит.

## Клавиши (по умолчанию, меняются в настройках управления)

`R`: гонка · `]`: следующая трасса · `I`: таблица · `G`: гараж. Остальное в разделе «Lap Race» настроек управления.

## Сборка из исходников

```
./gradlew build
```

Готовый мод: `build/libs/laprace-<версия>.jar` (файл `-sources.jar` для игры не нужен).

## Авторы и лицензии

- Код мода: лицензия [MIT](LICENSE).
- Код написан вместе с [Claude](https://claude.com) (Anthropic).
- Модели болида F1 и машины безопасности: **CoBeHok**.
- Звук двигателя: движок «tsp» из [Stunt Rally 3](https://github.com/stuntrally/stuntrally3), записал CryHam, лицензия [CC-BY-4.0](https://creativecommons.org/licenses/by/4.0/); звуки доработаны для Lap Race. Турбина, сброс давления и стартер синтезированы для Lap Race.
- Шрифты [Inter](https://github.com/rsms/inter) и [Michroma](https://github.com/googlefonts/Michroma-font): лицензия SIL Open Font License 1.1 (тексты в `assets/laprace/licenses`).

---

## English

> ⚠️ **Alpha.** Early development: expect bugs and unfinished parts. Please report problems in [Issues](https://github.com/mermen0101/lap-racer/issues).

> ⚠️ **The tracks world is required.** The built-in tracks route1–route6, pit lanes and pit boxes are tied to the coordinates of one world. In any other world the mod will not work correctly (tracks not found, wrong laps and pit stops). Download the world: [LapRace-tracks-world.zip](https://github.com/mermen0101/lap-racer/releases/tag/world-1), unzip it into `saves`.

**Lap Race** is a client-side Fabric mod for Minecraft 26.3: boat races with lap and sector timing, a position board, a racing-sim style HUD, pit stops with fuel, an F1 car model with liveries, a racing line, a best-lap ghost, a V8 engine sound and online races through the Lap Race server.

**Requires:** Minecraft 26.3, Fabric Loader 0.19.5+, Fabric API, Java 25.
**Optional:** Mod Menu, Boat HUD, AlinLib, Simple Voice Chat.

If the online features cannot reach the server (common in Russia), set **Proxy** in the mod's settings to *System* or to your own HTTP proxy address.

Code: MIT, written together with [Claude](https://claude.com) (Anthropic). Car models: CoBeHok. Engine sound: Stunt Rally 3 by CryHam (CC-BY-4.0). Fonts: Inter and Michroma (OFL 1.1).

### Data and online

Online is off until you agree: the mod asks the first time you enter a world. Before you answer, and if you refuse, the mod sends nothing anywhere. You can withdraw consent at any time: mod settings → **Online**.

With consent the mod connects to the mod author's server `pplracing.duckdns.org` (not PepeLand's). Sign-in goes through the Mojang session, as with any Minecraft server: no password or token reaches the Lap Race server.

**Passed on, not stored:** IP address, time and rate of requests, network request headers (part of any connection).

**Passed on, processed and stored:** Minecraft name and UUID, the mod version and a check of its code; on and near the tracks, 10 times a second: position, heading, speed, throttle, brake, revs, gear, fuel, pit lane; laps: time, sectors, track, session type; the chosen engine and livery, uploaded livery pictures; the world number and the address of the Minecraft server you play on.

Why: other players, the radar, the pit crew and live races; records and reviewing your own laps on the site; checking that laps are fair. Only the mod's author has access; nothing is given to third parties. Kept with no time limit. The only other external service is the Mojang session server (sign-in).
