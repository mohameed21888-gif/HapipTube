# إعداد التحديث التلقائي — خطوات لمرة واحدة بس

الملفات كلها جاهزة (`.github/dependabot.yml` + 3 ملفات workflows)، لكن فيه 4 حاجات GitHub معندوش
ملف إعدادات ليها — لازم تتعمل مرة واحدة من إعدادات الريبو نفسه بعد ما ترفع المشروع على GitHub.

## 1. إنشاء ملف التوقيع (لو لسه معملتوش)
```
keytool -genkey -v -keystore release.keystore -alias hapiptube -keyalg RSA -keysize 2048 -validity 10000
```
احتفظ بالملف ده وبكلمتي السر (الـ store والـ key) في مكان آمن — فقده يعني مينفعش تحدّث أي نسخة
قديمة اتثبتت عند عيلتك تاني (نفس تحذير keystore من HapipTube_SKILL.md §7).

## 2. تحويل ملف التوقيع لنص (Base64) وإضافته كـ Secret
```
base64 -w 0 release.keystore
```
انسخ الناتج، وروح على ريبو المشروع في GitHub:
Settings → Secrets and variables → Actions → New repository secret، وضيف الأربعة دول:
- `HAPIPTUBE_KEYSTORE_BASE64` (الناتج من الأمر فوق)
- `HAPIPTUBE_KEYSTORE_PASSWORD`
- `HAPIPTUBE_KEY_ALIAS`
- `HAPIPTUBE_KEY_PASSWORD`

## 3. تفعيل "فرملة الأمان" (Branch protection)
Settings → Branches → Add branch protection rule → اسم الفرع `main` → فعّل:
- Require status checks to pass before merging → اختار الفحص `assemble-debug` (من build-check.yml)
- Require a pull request before merging

ده اللي بيضمن إن أي تحديث (حتى اللي هيتدمج لوحده) ما يدخلش غير لو البناء نجح فعلًا.

## 4. السماح بـ Auto-merge على مستوى الريبو
Settings → General → Pull Requests → فعّل "Allow auto-merge"
(ده إعداد عام لازم يكون شغال عشان workflow الدمج التلقائي يقدر يستخدم خاصية GitHub نفسها)

## 5. اجعل الريبو عامًا (Public) — شرط التحديث داخل التطبيق
التطبيق بيقرا آخر إصدار من GitHub بدون أي token (مش هنحط مفتاح جوه الـ APK). لو الريبو خاص الفحص هيرد
"مفيش إصدار منشور" حتى لو فيه. (الكود نفسه مفيهوش أسرار: الـ keystore وكلماته في Secrets بس، و`.gitignore` بيمنع رفعه.)
الريبو بيتمرّر للتطبيق تلقائيًا وقت البناء (`github.repository`) — مفيش حاجة تكتبها بإيدك.

## بعد كده؟
مفيش. الأربعة خطوات دول بيتعملوا مرة واحدة بس عمر المشروع كله. من بعدها، السلسلة كلها
(Dependabot → فحص بناء → دمج تلقائي للتحديثات الصغيرة → بناء وتوقيع ونشر) بتشتغل لوحدها.

## لو عايز ترجع تحديث حصلت فيه مشكلة
روح Releases في الريبو، افتح آخر إصدار المشكلة فيه، شيل علامة "Set as the latest release" —
الأجهزة اللي لسه ما حدّثتش مش هتشوفه (التطبيق بيقرا "latest" بس). **لكن** اللي حدّث فعلًا مش هيرجع: أندرويد
بيمنع تثبيت نسخة أقدم فوق أحدث. العلاج الحقيقي = إصلاح جديد يتدفع على main فيطلع بنسخة أحدث تلقائيًا.

## ملاحظات تشغيل (أُضيفت 2026-11-29 بعد مراجعة الـ workflows بـ actionlint)
- **أول push للمشروع:** `build-check.yml` هيشتغل على `main` تلقائيًا. لو فشل، افتح تبويب Actions واقرأ أنهي خطوة وقعت —
  ده الاختبار الحقيقي الأول لكل حاجة (Gradle Sync، JitPack، R8، مكتبة MP3).
- **خطوة "libandroidlame.so for arm64-v8a":** لو فشلت يبقى مكتبة MP3 (TAndroidLame) مش مبنية لـ arm64 — التطبيق كان هيقع
  وقت استخراج أول MP3. التفاصيل والحلول في TRACKING.md قسم "مخاطر مفتوحة".
- **النشر التلقائي:** دمج Dependabot التلقائي بيتم بـ GITHUB_TOKEN، وGitHub بيمنع أحداث GITHUB_TOKEN من تشغيل workflows جديدة،
  فـ `release.yml` ليه كمان تشغيل مجدول كل 6 ساعات يلحق أي commit على main معندوش إصدار. أسوأ حالة: تحديث تلقائي يتأخر
  نشره حوالي 6 ساعات. (الـ workflow بيتخطى لو الإصدار موجود، فمفيش نشر مكرر.)
- **Gradle:** الإصدار متثبّت في `gradle/wrapper/gradle-wrapper.properties` (8.14.3 — الحد الأدنى لـ AGP 8.12.x هو 8.13، ومش بيدعم Gradle 9).
  Dependabot بيحدّث الملف ده؛ الـ wrapper jar نسخة رسمية من مستودع Gradle عند tag `v8.9.0`، والـ CI بيتحقق منه (`validate-wrappers`).
- **`.gitignore`:** بيمنع رفع `*.keystore` / `*.jks`. ما تشيلش القاعدة دي أبدًا.
- **Dependabot:** تحديثات Kotlin + KSP + Compose plugin بتيجي في Pull Request واحد مجمّع (لأنها مربوطة ببعض)، ومتتدمجش
  تلقائيًا — ضغطة Merge يدوية. ابدأ بعد أول push من Insights → Dependency graph → Dependabot تتأكد إنه شايف `app/build.gradle.kts`.

