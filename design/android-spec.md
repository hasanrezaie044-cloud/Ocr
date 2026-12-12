# راهنمای پیاده‌سازی رابط — نسخهٔ ۳ (اندروید)

این فایل طراحی نهایی `design/ui-preview/` را به کد اندروید نگاشت می‌کند.
همهٔ مقادیر بر پایهٔ صفحهٔ ۳۶۰dp هستند (تصاویر با ۳px بر dp رندر شده‌اند).

## ۱) فونت

| نقش | فایل | وزن | اندازه |
|---|---|---|---|
| Display / سرتیتر صفحه | `Shabnam-Bold.ttf` | Bold | 20–22 sp |
| عنوان بخش | `Shabnam-Bold.ttf` | Bold | 14.5–16 sp |
| متن اصلی | `Shabnam-Regular.ttf` | Regular | 13 sp |
| برچسب / چیپ | `Shabnam-Medium.ttf` | Medium | 11–11.5 sp |
| زیرنویس | `Shabnam-Regular.ttf` | Regular | 9.5 sp |
| عددهای بزرگ آماری | `Shabnam-Bold.ttf` | Bold | 17–20 sp، ارقام فارسی |

- فونت در `app/src/main/res/font/` قرار می‌گیرد؛ `android:textDirection="rtl"` و ارقام فارسی
  (`NumberFormat` با `Locale("fa","IR")`) برای همهٔ اعداد.
- حداکثر بزرگ‌نمایی متن سیستم ۱٫۳ (`maxFontScale`) تا چیپ‌ها نشکنند.

## ۲) رنگ‌ها

```xml
<!-- values/colors.xml — light -->
<color name="bg">#FFF4F1EA</color>
<color name="surface">#FFFFFFFF</color>
<color name="surface2">#FFFAF8F2</color>
<color name="ink">#FF0E1B17</color>
<color name="ink2">#FF54645E</color>
<color name="ink3">#FF8B9994</color>
<color name="primary">#FF0C6F5C</color>
<color name="primary_dark">#FF06483C</color>
<color name="primary_container">#FFDDEFE8</color>
<color name="lime">#FFCFF06B</color>
<color name="ok">#FF17875A</color>   <color name="warn">#FFA9741E</color>   <color name="bad">#FFC0453A</color>
<color name="stroke">#1F0E1B17</color>   <!-- 12% ink: hairline -->
```

```xml
<!-- values-night/colors.xml -->
<color name="bg">#FF0E1412</color>
<color name="surface">#FF18211F</color>
<color name="surface2">#FF1F2A27</color>
<color name="ink">#FFEDF4F1</color>
<color name="primary">#FF3FC3A8</color>
<color name="stroke">#14FFFFFF</color>
```

نگاشت Material 3: `primary=primary`، `onPrimary=#FFFFFF`،
`primaryContainer=primary_container`، `surface=surface`، `background=bg`، `error=bad`،
`tertiary=lime` (فقط برای CTA روی سطح سبز تیره).

## ۳) ابعاد

```xml
<dimen name="screen_pad">24dp</dimen>
<dimen name="card_gap">24dp</dimen>
<dimen name="card_radius">28dp</dimen>
<dimen name="card_radius_sm">22dp</dimen>
<dimen name="btn_height">56dp</dimen>
<dimen name="btn_radius">26dp</dimen>
<dimen name="row_min_height">56dp</dimen>
<dimen name="touch_min">48dp</dimen>
<dimen name="nav_height">68dp</dimen>
<dimen name="nav_margin">26dp</dimen>
```

- حاشیهٔ افقی همه‌جا ۲۴dp؛ فاصلهٔ کارت‌ها ۲۴dp؛ شعاع کارت ۲۸dp، دکمه ۲۶dp (pill).
- هدف لمس هر آیکن‌دکمه ≥ ۴۸dp (حتی وقتی آیکن ۲۲dp است).
- نوار وضعیت ۲۴dp و ناحیهٔ حرکتی ۲۴dp همیشه از محتوا جدا می‌شوند؛ محتوا با
  `WindowInsetsCompat` padding می‌گیرد (edge-to-edge با `enableEdgeToEdge()`).

## ۴) اجزای کلیدی

**ناوبری شناور** — `Surface` با `RoundedCornerShape(34.dp)`، سایهٔ ۱۰dp،
`padding(horizontal = 22.dp)`، `bottom = 26.dp + navBarInset`؛ آیتم فعال = قرص
`100×52dp` با `primary` و آیکن سفید، بقیه `ink3`.

**دکمه‌ها** — `Button` با `shape = RoundedCornerShape(26.dp)`، ارتفاع ۵۶dp،
آیکن پیش‌رو در RTL (سمت راست متن): `Icon(painter, null, Modifier.size(18.dp))` بعد از
`Text` در `Row` با `horizontalArrangement = Arrangement.Center`.
انواع: filled (primary)، tonal (primary_container)، outlined (stroke)، danger (bad).

**چیپ وضعیت** — ارتفاع ۴۰dp، شعاع ۱۸dp، آیکن کوچک ۱۲dp سمت راست متن،
رنگ جفت `ok/ok_c`, `warn/warn_c`, `bad/bad_c`.

**دیالوگ تأیید** — `AlertDialog` با نشان آیکن ۲۸dp/`84dp` در گوشهٔ شروع (راست)،
عنوان Bold ۱۷٫۵sp، متن ۱۳٫۵sp و دو دکمه با آیکن (حذف/trash و انصراف بدون آیکن).

**نوار پیام (Snackbar)** — پس‌زمینهٔ `#123B2C`، آیكن `check_circle` سبز روشن، متن ۱۳sp.

## ۵) حرکت

- ورود کارت‌ها: `fadeIn + slideInVertically(8dp)` با ۱۸۰ms.
- نوار پیام: `SnackbarDuration.Short`، بالای نوار شناور (`anchor`).
- تغییر زبانهٔ نمایشگر: `Crossfade(160ms)`؛ حالت تیره با `animateColorAsState(220ms)`.

## ۶) آیکن‌ها

Material Symbols (Rounded, weight 400، optical 24): `photo_camera`, `image`, `picture_as_pdf`,
`description`, `home`, `schedule`, `notifications`, `person`, `settings`, `school`, `table_chart`,
`label`, `share`, `download`, `search`, `check`, `check_circle`, `error`, `delete`, `edit`,
`add`, `close`, `content_copy`, `refresh`, `grid_view`, `list`, `swap_vert`, `flip`, `crop_free`,
`wifi_off`, `info`, `arrow_back`, `tune`.

## ۷) فایل‌های مرجع

| صفحه | فایل |
|---|---|
| ۰۱ خانه | `01-home.png` |
| ۰۲ آخرین اسکن‌ها | `02-last-scans.png` |
| ۰۳ ورود از PDF | `03-pdf-import.png` |
| ۰۴ تنظیم لبه‌ها | `04-crop.png` |
| ۰۵ دوربین | `05-camera.png` |
| ۰۶ پردازش | `06-processing.png` |
| ۰۷–۰۹ نمایشگر (داده/تصویر/اطمینان) | `07-*.png`, `08-*.png`, `09-*.png` |
| ۱۰ برچسب‌گذاری | `10-labeling.png` |
| ۱۱ ساختار جدول | `11-layout-editor.png` |
| ۱۲ مرکز آموزش | `12-training-center.png` |
| ۱۳ مدیریت مدل‌ها | `13-model-manager.png` |
| ۱۴ تشخیص فنی | `14-diagnostics.png` |
| ۱۵ تنظیمات | `15-settings.png` |
| ۱۶ تأیید حذف / خطا / خالی | `16-*.png` |
| ۱۷ نمایشگر تیره | `17-dark-viewer.png` |
| ۲۰ راهنمای چیدمان | `20-android.png` |
| ۲۱ کتابخانهٔ اجزا | `21-components.png` |

## ۸) وضعیت پیاده‌سازی

| مرحله | فایل | وضعیت |
|---|---|---|
| فونت Shabnam (۴ وزن) | `app/src/main/res/font/shabnam_*.ttf` | ✅ |
| پالت + تایپوگرافی + Shapes | `ui/theme/Theme.kt` | ✅ |
| توکن‌ها (فاصله، شعاع، رنگ‌های وضعیت) | `ui/theme/Tokens.kt` | ✅ |
| کیت اجزا (کارت، دکمهٔ pill، چیپ، سرصفحه) | `ui/theme/FormOcrComponents.kt` | ✅ |
| نوار پیمایش شناور | `ui/HomeScreen.kt` (`AppBottomBar`, `NavPillItem`) | ✅ |
| کارت رکورد ۲۸dp + چیپ وضعیت | `ui/HomeScreen.kt` (`RecordCard`) | ✅ |
| دیالوگ تأیید آیکن‌دار | `ui/HomeScreen.kt` (`confirmDelete`) | ✅ |
| هیروی گرادیانی + CTA لیمویی | `ui/HomeScreen.kt` (`HeroScanCard`) | ✅ |
| دکمه‌های خروجی و چیپ‌های اطمینان | `ui/ReviewScreen.kt` | ✅ |
| کارت‌های تنظیمات ۲۲dp | `ui/SettingsScreen.kt` | ✅ |
| بازبینی آموزشی/آزمایشی | `ui/TrainingScreens.kt` — کارت‌ها از `shapes.medium` (=۲۸dp) تم | ✅ |
| شیرازهٔ یکسان شعاع‌ها (۱۸/۲۲/۲۸) در همهٔ صفحه‌ها | `ui/*.kt` | ✅ |
| رنگ‌های روی لایه‌های تیره (`OverlayColors`) | `ui/theme/Tokens.kt` + دوربین/برش/ویرایشگر/بازبینی اسکن | ✅ |
| نوار بالای شفاف روی کاغذ (بدون نوار سفید) | `TopAppBarDefaults` در ۹ نوار | ✅ |
| ورودی v3: کاشی آیکن ۱۰۴dp + headline + دو pill | `ui/ImportScreen.kt` | ✅ |
| دکمهٔ تأیید لیمویی روی صفحهٔ تیره | `ui/ScanReviewScreen.kt` | ✅ |

آخرین تأیید CI: اجرای `48955087400` روی `d95e4fb` — سبز (تست‌های واحد، APK ریلیز، بنچمارک اسکنر، آموزش مدل چیدمان).
