# AutoFlow Recorder V7 - Precision Hybrid Recorder

تطبيق Android خاص للاستخدام الشخصي لتسجيل وتنفيذ خطوات الأتمتة اليومية على الهاتف.

## أهم تعديلات V7

- تسجيل الضغطات من مصدر الحدث نفسه وليس دائمًا من الأب clickable، وهذا يحسن النقر على الأيقونات الفرعية مثل Play/Favorite/Back داخل المشغلات.
- تنفيذ النقرات بإحداثيات العنصر الحالي أولًا عبر dispatchGesture ثم fallback إلى ACTION_CLICK.
- دعم Long Click.
- دعم السحب والتمرير مع repeatCount للحركات المتتالية.
- دعم عناصر Progress/SeekBar عند توفر RangeInfo و ACTION_SET_PROGRESS.
- دعم كتابة النصوص عبر ACTION_SET_TEXT.
- لا توجد طبقة Overlay كاملة فوق الشاشة، فقط فقاعة صغيرة للإيقاف، حتى لا تتجمد الشاشة.
- minSdk = 24 لأن dispatchGesture مدعوم من Android 7.0 وما بعده.

## ملاحظة تقنية مهمة

Android لا يسمح لتطبيق عادي بدون Root/Shizuku بتسجيل اللمس الخام 100% من النظام دون اعتراض الشاشة. لذلك يستخدم V7 أسلوب Hybrid:

1. Accessibility node selectors.
2. إحداثيات العنصر الحالي.
3. fallback إلى ACTION_CLICK/ACTION_SCROLL/ACTION_SET_TEXT.

هذا هو أفضل مسار عملي لتطبيق APK عادي يعمل بدون Root وبدون تجميد.

## البناء

```bash
gradle clean :app:assembleDebug --stacktrace --no-configuration-cache
```

## بعد التثبيت

- أوقف خدمة Accessibility ثم شغلها من جديد.
- احذف المهام القديمة وسجل مهام جديدة، لأن V7 يخزن بيانات selector أوسع من الإصدارات السابقة.
