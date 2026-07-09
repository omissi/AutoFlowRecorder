# AutoFlow Recorder V8

تطبيق Android شخصي للأتمتة اليومية باستخدام Kotlin + Jetpack Compose + AccessibilityService.

## V8 Precision Hybrid Mode

هذه النسخة تستخدم أسلوب Hybrid Auto Mode:

- تسجيل العنصر الفعلي عبر Accessibility Node.
- حفظ viewId / text / contentDescription / className / parent / bounds.
- حفظ إحداثيات fallback من Bounds عند تعذر العثور على العنصر.
- تنفيذ ACTION_CLICK للأزرار والقوائم والملفات والمشغلات عندما يكون العنصر واضحًا.
- تنفيذ dispatchGesture كخطة بديلة للنقر والسحب.
- انتظار ظهور العنصر قبل تنفيذ الخطوة حتى لا يتم تخطي النقرات بسبب بطء فتح الشاشة.
- دعم السحب عبر scroll events و gestures.
- دعم السلايدات / SeekBar عبر ACTION_SET_PROGRESS عند توفرها.
- يعمل بدون طبقة شفافة على كامل الشاشة حتى لا يسبب تجميد أو ثقل في الكيبورد.
- يستخدم فقاعة صغيرة TYPE_ACCESSIBILITY_OVERLAY للإيقاف فقط.

## التوافق

- Android 7.0 API 24 فما فوق.
- compileSdk 35 / targetSdk 35 / minSdk 24.
- لا يحتاج إنترنت ولا سيرفر.
- يحتاج تفعيل Accessibility Service.

## ملاحظة تقنية مهمة

بدون Root أو Shizuku لا يسمح Android لتطبيق عادي بتسجيل اللمس الخام 100% من النظام بدون اعتراض الشاشة. لذلك V8 يستخدم أفضل طريقة آمنة ومستقرة: Accessibility Node + Coordinate fallback + Gesture Replay.

## البناء

يتم البناء عبر GitHub Actions من الملف:

.github/workflows/android-build.yml

