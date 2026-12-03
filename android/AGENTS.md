# Android Pricepi

- `app/src/main/java/ru/pricepi/staff/` — нативный Java-клиент `ru.pricepi.staff`. `MainActivity.java` отвечает за навигацию и фоновые запросы, `Ui.java` — за общие элементы и оформление.
- `OrderScreens.java`, `BookingRules.java`, `RangePicker.java` — заказы, календарь и периоды. `FleetScreens.java` — парк и настройки профиля. `UserScreens.java` — управление пользователями для супер-админа. `RevenueScreen.java` — аналитика, `BookingPush.java` — уведомления.
- `StaffApi.java` — вход, сессия и служебные запросы. При изменении контракта смотри `../api/src/`, маршруты `../infra/gateway/spec.js` и миграции `../supabase/migrations/`. Проверка прав выполняется сервером.
- Ищи по файлу или символу через `rg`. Правь только запрошенное. Переиспользуй `Ui`, `StaffApi` и шаблоны соседних экранов. Для каждой правки запускай ближайшую полезную проверку и указывай, что проверено.
- Сборка для эмулятора и приёмки должна использовать настоящий HTTPS API и подключённую БД. Собирай обычный пакет `ru.pricepi.staff` без `-PpricepiDemo`. Для другого реального сервера явно укажи `-PpricepiApiUrl=https://...`. Не создавай офлайн, mock или demo-варианты для установки и приёмки. Не подменяй ответы API локальными данными.

Из корня проекта собери и установи APK на нужный эмулятор.

```powershell
.\android\gradlew.bat -p android :app:bookingRulesTest :app:lintDebug :app:assembleDebug
adb devices -l
adb -s <id-эмулятора> install -r android/app/build/outputs/apk/debug/app-debug.apk
```
