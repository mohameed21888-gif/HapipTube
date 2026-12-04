# HapipTube — حالة المشروع: مراحل 1-8 + محرك تنزيل v2 (راجع 03_TRACKING.md للحالة الفعلية)

تطبيق Android Native (Kotlin + Compose + Room) لإدارة الوسائط — توزيع شخصي/عائلي فقط (D-006).
المرجع الكامل: HapipTube_SKILL.md / INSTRUCTIONS.md / TRACKING.md.

## اللي موجود فعليًا
- هيكل Gradle كامل + Gradle wrapper (9.6.0) + Room (Entity/DAO/Database) + Compose shell (4 تبويبات، كلها منفّذة).
- استخراج الروابط: NewPipeExtractor خلف `MediaExtractorAdapter` (D-009).
- تنزيل فعلي بـ `DownloadWorker` (WorkManager + Foreground Service من نوع dataSync) + ترميز MP3 بـ MediaCodec + LAME (D-010).
- `.github/`: Dependabot + build-check + دمج تلقائي لـ patch/minor + نشر تلقائي (D-012) — الإعداد اليدوي في `CI-CD-SETUP.md`.

## ملاحظة (قديمة): كانت هذه القائمة قبل المراحل 2–6؛ المشغّل والتحديث والموصّلات موجودة الآن، راجع 03_TRACKING.md
## لسه مش موجود (مراحل قادمة)
Batch/Queue (4)، المشغّل/مركز المشاهدة (5)، المصادر + Share/Deep Link (6)، التحديث داخل التطبيق (7).
الواجهة الحالية لا تقدر تبدأ تنزيل: الـ Worker موجود لكن مفيش شاشة بتنشئ المهام بعد.

## تشغيل محلي
افتح المجلد في Android Studio (JDK 17)، Gradle Sync. جهاز/Emulator **arm64** فقط:
الـ APK بيتبني لـ `arm64-v8a` بس، فـ emulator x86 هيرفض التثبيت (INSTALL_FAILED_NO_MATCHING_ABIS).
