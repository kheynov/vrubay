# Baseline Profile для ТВ

[Профиль](src/main/baseline-prof.txt) дополняет правила из зависимостей. В нём только
классы и методы `ru.kheynov.vrubay`, которые ART отметил при старте с сохранённым
адресом сервера, подключении к вечеринке, показе очереди и переходах в полный экран.
Для обычной сборки ничего записывать не нужно: Android Gradle Plugin упаковывает
профиль в APK, а R8 адаптирует правила к оптимизированному коду.

## Как обновить профиль

После крупных изменений запуска или интерфейса повторите запись. Нужен **отдельный
тестовый эмулятор** Android 11 (Google APIs, не Google Play), `adb` и `profgen`
из Android SDK в PATH. Команды запускаются из корня проекта в одной сессии.
Вариант `record` нужен только для записи: без отладчика и без переименования методов.

```sh
./gradlew -PrecordProfile :tv:assembleRecord
serial=emulator-5554  # замените на свой из adb devices
emu() { adb -s "$serial" "$@"; }
pkg=ru.kheynov.vrubay
receiver=$pkg/androidx.profileinstaller.ProfileInstallReceiver
dir=build/baseline
mkdir -p "$dir"
cp tv/build/outputs/apk/record/tv-record.apk "$dir/base.apk"
emu install -r "$dir/base.apk"
emu shell am start -n "$pkg/.MainActivity"
```

Подключите эмулятор к тестовому серверу. Подготовьте клип на паузе и несколько
заказов. Следующие команды сбрасывают **только профиль компиляции** приложения.
Не запускайте их на домашнем ТВ.

```sh
emu root
emu wait-for-device
emu shell am broadcast -a androidx.profileinstaller.action.SKIP_FILE \
  --es EXTRA_SKIP_FILE_OPERATION WRITE_SKIP_FILE "$receiver"
emu shell am force-stop "$pkg"
emu shell cmd package compile -f -c -m verify "$pkg"
emu shell am start -W -n "$pkg/.MainActivity"
```

Дождитесь очереди. Несколько раз откройте полный экран и вернитесь
(`emu shell input keyevent KEYCODE_MENU`), переместите фокус стрелками.
Сохраните профиль (ожидается `result=12`), декодируйте его с **тем же** APK
и проверьте правила перед заменой файла:

```sh
emu shell am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE "$receiver"
sleep 2
emu pull "/data/misc/profiles/cur/0/$pkg/primary.prof" "$dir/current.prof"
profgen dumpProfile -p "$dir/current.prof" -a "$dir/base.apk" -o "$dir/current.txt"
grep -E '^[HSP]*Lru/kheynov/vrubay/' "$dir/current.txt" | LC_ALL=C sort -u > "$dir/rules.txt"
wc -l "$dir/rules.txt"
head "$dir/rules.txt"
```

```sh
test -s "$dir/rules.txt" && cp "$dir/rules.txt" tv/src/main/baseline-prof.txt
./gradlew :tv:assembleBenchmark :tv:assembleRelease
```

## Как сравнить на ТВ

Сохраните APK и соответствующий ему файл `.dm` до и после изменения. Для каждого
варианта возьмите путь к `.dm` из `baselineProfiles` в `output-metadata.json`
по уровню API телевизора. Пример для Android 11 (API 30):

```sh
out=tv/build/outputs/apk/benchmark
tv() { adb -s "$TV_SERIAL" "$@"; }  # задайте TV_SERIAL из adb devices
tv shell getprop ro.build.version.sdk
tv install-multiple -r "$out/tv-benchmark.apk" "$out/baselineProfiles/1/tv-benchmark.dm"
tv shell dumpsys package dexopt | grep -F -A2 '[ru.kheynov.vrubay]'
```

Проверьте `speed-profile` и `install-dm`. Сравнивайте на одной сцене с клипом
на паузе. Пропустите прогрев, затем перед каждым запуском остановите процесс
(`tv shell am force-stop ru.kheynov.vrubay`). У `tv shell am start -W -n ru.kheynov.vrubay/.MainActivity`
берите медиану `TotalTime` только для `COLD`. Это время до первого кадра, не до готовности видео.
Для анимаций сбросьте `tv shell dumpsys gfxinfo ru.kheynov.vrubay reset`, сделайте
одинаковое число переходов и снимите статистику той же командой без `reset`.

[Ручной сбор профиля в документации Android](https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure)
