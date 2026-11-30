# POC — NewPipeExtractor vs yt-dlp (D-009) — نتيجة أولية

## ما أمكن قياسه فعليًا من بيئتي (بدون Android SDK)
- تكامل NewPipeExtractor اتكتب فعليًا (مش stub): `NewPipeDownloaderImpl` (OkHttp) + `NewPipeExtractorAdapter.resolve()`
  باستخدام `StreamInfo.getInfo(url)` الحقيقية، مربوطة بـ `NewPipe.init()` في `HapipTubeApp`.
- الكود اتفحص نحويًا بـ Kotlin Compiler محمّل فعليًا، واتصلح فيه 3 أخطاء حقيقية أثناء المراجعة (راجع
  HapipTube_TRACKING.md لتفاصيلها، أهمها: OkHttp 4.x غيّر ترتيب باراميترات `RequestBody.create`
  لصيغة Kotlin extension جديدة، وكان الكود مكتوب بالترتيب القديم).

## حجم تقديري (أقرب ما وصلت له من بيانات موثقة بدون بنش مارك فعلي عندي)
مفيش بيئة عندي تبني APK حقيقي، لكن لقيت بيانات حقيقية من مشاريع منشورة فعليًا بتوضح الفرق:

| المحرك | الإضافة التقريبية لحجم APK | السبب |
|---|---|---|
| **NewPipeExtractor** | قليلة جدًا (مكتبة Kotlin/Java عادية، بدون runtime منفصل) | مجرد JAR يتماشى مع بقية كود Kotlin الموجود أصلًا |
| **yt-dlp عبر Chaquopy** (Python runtime كامل داخل أندرويد) | عشرات الميجابايتات إضافية على الأقل — مشاريع حقيقية منشورة بتاخد المحرك ده بتوصل لـ APK بحجم 50-90+ ميجا بس عشان الـ runtime نفسه (قبل أي كود فعلي) | محتاج يشيل مُفسّر Python كامل + مكتبة قياسية جوه التطبيق، ده تكلفة ثابتة تتدفع حتى لو استخدمت سطر Python واحد بس |

## القرار (D-009 — محدّث ومُثبَّت الآن في INSTRUCTIONS.md)
**NewPipeExtractor هو محرك المرحلة 2** — السبب: فرق حجم APK كبير وواضح لصالحه (عشرات الميجا أقل)، تكامل Kotlin
أصلي بدون طبقة Python إضافية، وتغطيته (يوتيوب + SoundCloud + Bandcamp + PeerTube) كافية تمامًا
للمرحلة دي حسب الترتيب التدريجي المتفق عليه في SKILL.md §6.

**yt-dlp يفضل مرشّح مؤجل** لمنصة لاحقة لو احتجنا تغطية مواقع NewPipeExtractor مش بتدعمها، كمحرك
ثانٍ منفصل تمامًا خلف نفس `MediaExtractorAdapter` — مش بديل كامل، إضافة لاحقة.

## لسه محتاج تأكيد فعلي منك في Android Studio
1. Gradle Sync يعدي بدون أخطاء (خصوصًا JitPack resolution لـ NewPipeExtractor).
2. `StreamInfo.getInfo()` يرجع نتائج حقيقية لرابط يوتيوب تجريبي إنت مالك حق تحميله.
3. حجم APK الفعلي بعد `assembleDebug` (رقم حقيقي بدل التقديرات أعلاه).
