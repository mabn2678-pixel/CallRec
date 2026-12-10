# رخص المكتبات الخارجية (Third-Party Licenses)

يستخدم تطبيق **CallRec** (تطبيق تسجيل مكالمات شخصي ومحلي بالكامل) المكتبات مفتوحة المصدر التالية فقط، دون أي مكتبات تحليلات أو تتبع أو شبكات خارجية:

| المكتبة | المعرّف (Artifact) | الرخصة | الاستخدام وملاحظات الامتثال |
| --- | --- | --- | --- |
| **AndroidX Core / Activity / Fragment / Lifecycle** | `androidx.core:core-ktx`, `androidx.activity:activity-compose`, `androidx.fragment:fragment-ktx`, `androidx.lifecycle:*` | **Apache-2.0** | البنية الأساسية لـ Android وإدارة دورة الحياة وتوافق `FragmentActivity` مع `BiometricPrompt`. |
| **Jetpack Compose & Material 3** | `androidx.compose.*` (BOM), `androidx.compose.material3` | **Apache-2.0** | واجهة المستخدم العربية (RTL) بالكامل وفق نظام Material Design 3. |
| **AndroidX Room** | `androidx.room:room-runtime`, `room-ktx`, `room-compiler` | **Apache-2.0** | قاعدة البيانات المحلية SQLite لتخزين بيانات التسجيلات المشفرة على الجهاز فقط. |
| **AndroidX Media3 (ExoPlayer)** | `androidx.media3:media3-exoplayer`, `media3-ui`, `media3-common` | **Apache-2.0** | تشغيل التسجيلات محلياً داخل `PlayerContent` مع دعم التحكم بالسرعة والتنقل. |
| **AndroidX Biometric** | `androidx.biometric:biometric` | **Apache-2.0** | قفل التطبيق بالبصمة أو قفل الجهاز (`BIOMETRIC_STRONG \| DEVICE_CREDENTIAL`). |
| **Kotlinx Coroutines** | `org.jetbrains.kotlinx:kotlinx-coroutines-*` | **Apache-2.0** | إدارة العمليات غير المتزامنة والتدفقات (`StateFlow` / `Flow`) على خيوط الخلفية. |
| **libadb-android** | `com.github.MuntashirAkon:libadb-android:3.1.1` | **Apache-2.0** | عميل Wireless ADB محلي (على نفس الجهاز فقط: Wi-Fi محلي أو `127.0.0.1`) لإطلاق خدمة الشيل المستقلة مرة واحدة. |
| **spake2-android** *(اعتمادية عابرة داخل `libadb-android`)* | `com.github.MuntashirAkon:spake2-android` | **LGPL-3.0** | تُستخدم في بروتوكول مصافحة الاقتران اللاسلكي (SPAKE2) داخل `libadb-android`. **ملاحظة:** CallRec تطبيق شخصي غير موزع تجارياً؛ في حال إعادة التوزيع العام يجب الالتزام بشروط LGPL-3.0 (توفير إمكانية إعادة الربط أو الكود المصدري وفق الرخصة). |
| **Conscrypt Android** | `org.conscrypt:conscrypt-android:2.5.3` | **Apache-2.0** | مزوّد TLSv1.3 لاتصالات Wireless ADB المحلية على Android 11+. |
| **Bouncy Castle (`bcprov` / `bcpkix`)** | `org.bouncycastle:bcprov-jdk15to18:1.81`, `bcpkix-jdk15to18:1.81` | **MIT (Bouncy Castle License)** | توليد شهادة X.509 الذاتية للاقتران المحلي بـ ADB داخل `AdbIdentity`. |
| **Cairo Font** | `app/src/main/res/font/cairo.ttf` | **SIL OFL-1.1** | خط عربي مدمج محلياً داخل موارد التطبيق دون الحاجة لأي اتصال بالإنترنت. |

---

## إشارة معمارية (Design Attribution)

- لا يستخدم **CallRec** مكتبة **Shizuku** الخارجية نهائياً (لا يوجد أي اعتماد على `dev.rikka.shizuku:api` ولا `ShizukuProvider`).
- فكرة فصل عملية شيل مستقلة بصلاحيات `UID 2000` عبر `app_process` وتبادل الـ `IBinder` عبر `ContentProvider` (`ShellBinderProvider`) مع `linkToDeath` مستلهمة معمارياً من نمط التصميم المفتوح في مشروع **RikkaApps/Shizuku** (رخصة **Apache-2.0**)، وقد أُعيد تنفيذها بالكامل بشكل مستقل وبسيط ومخصص حصراً لاحتياجات التسجيل المحلي داخل CallRec دون استخدام `LocalSocket`.
