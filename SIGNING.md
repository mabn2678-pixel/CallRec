# دليل توقيع نسخة الإصدار (Release Signing Guide)

## لماذا الاحتفاظ بمفتاح التوقيع (Keystore) أمر بالغ الأهمية؟

1. يربط نظام أندرويد صلاحية تثبيت التحديثات فوق التطبيق المثبّت بتطابق شهادة التوقيع (Signing Certificate).
2. يرتبط مفتاح التشفير المخزّن داخل **AndroidKeyStore** (`callrec-recording-key`) بحزمة التطبيق وتوقيعه؛ فإذا فقدت ملف الـ Keystore واضطررت لإزالة التطبيق لإعادة تثبيته بتوقيع جديد، **ستفقد جميع التسجيلات المشفّرة وقاعدة البيانات المحلية**.
3. لذلك أنشئ ملف Keystore **مرة واحدة فقط** واحتفظ بنسخة احتياطية مشفّرة منه (مع كلمة السر) في مكان آمن خارج الهاتف (مثل وحدة تخزين خارجية أو مدير كلمات مرور).

---

## 1) إنشاء Keystore مرة واحدة عبر `keytool`

نفّذ الأمر التالي على جهازك الشخصي (استبدل كلمة السر واسم المالك بقيمك الخاصة):

```bash
keytool -genkeypair -v \
  -keystore callrec-release.jks \
  -alias upload \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

> **تنبيه أمني:** لا ترفع ملف `*.jks` أو `*.keystore` ولا كلمات السر إلى Git أو أي مستودع عام أبداً.

---

## 2) إعداد متغيرات البيئة وبناء نسخة Release

يقرأ ملف `app/build.gradle.kts` إعدادات توقيع `release` تلقائياً من متغيرات البيئة دون كتابة أي كلمة سر داخل الكود:

- `KEYSTORE_PATH`: المسار الكامل لملف الـ keystore (الافتراضي: `${rootDir}/my-upload-key.jks`).
- `STORE_PASSWORD`: كلمة سر ملف الـ keystore.
- `KEY_PASSWORD`: كلمة سر المفتاح (`alias = "upload"`).

مثال لبناء ملف APK الموقّع من الطرفية:

```bash
export KEYSTORE_PATH="/path/to/callrec-release.jks"
export STORE_PASSWORD="your-strong-store-password"
export KEY_PASSWORD="your-strong-key-password"

./gradlew assembleRelease
```

سيتم إنتاج ملف الإصدار الموقّع في:

```text
app/build/outputs/apk/release/app-release.apk
```

---

## 3) النسخ الاحتياطي قبل أي تحديث

- احتفظ دائماً بنسخة احتياطية من ملف `callrec-release.jks` وبيانات (`alias`, `STORE_PASSWORD`, `KEY_PASSWORD`) في مكانين آمنين منفصلين.
- لتصدير أي تسجيل مهم كنسخة احتياطية مقروءة قبل نقل الجهاز، افتح التسجيل داخل CallRec واضغط **«تصدير التسجيل»** لحفظ نسخة `.m4a` في المكان الذي تختاره.
