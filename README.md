# AutoFlow Recorder

تطبيق Android خاص للأتمتة الشخصية داخل الهاتف. مبني بلغة Kotlin وJetpack Compose.

## الفكرة

- تسجيل taps وswipes أثناء استخدام الهاتف.
- فتح تطبيق مستهدف قبل التسجيل أو التنفيذ.
- حفظ المهمة محليًا داخل SharedPreferences.
- إعادة تنفيذ الخطوات عبر AccessibilityService وdispatchGesture.
- بدون إنترنت وبدون خادم.

## الأذونات المطلوبة

1. Accessibility Service: لتنفيذ gestures.
2. Draw over other apps: لإظهار طبقة التسجيل فوق التطبيقات.

## طريقة الاستخدام

1. افتح التطبيق.
2. فعّل Accessibility Service.
3. فعّل Overlay permission.
4. اختر التطبيق المستهدف أو اكتب Package Name يدويًا.
5. اضغط بدء التسجيل.
6. نفذ خطواتك على الهاتف.
7. اضغط إيقاف وحفظ من الشريط العلوي.
8. من قائمة المهام اضغط تنفيذ.

## ملاحظات مهمة

- لا تسجل كلمات مرور أو بيانات حساسة.
- بعض التطبيقات البنكية أو المحمية قد تمنع الأتمتة.
- التطبيق مخصص للاستخدام الشخصي وليس للنشر على Google Play.

## V3 build fix

This version adds `gradle.properties` with `android.useAndroidX=true`, which is required for Jetpack Compose and AndroidX libraries.

## Background recording indicator

Recording is handled by an AccessibilityService plus a very transparent overlay. A small circular floating indicator appears over apps:

- `REC` means recording is active.
- The number below `REC` is the number of captured steps.
- Tap the circle to stop and save.
- During playback, `RUN` shows the current executed step count.
