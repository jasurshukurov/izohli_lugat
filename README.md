# O‘zbek tilining izohli lug‘ati

O‘zbekcha so‘zlarning ma’nosini internetsiz qidiring. **Kitob**, **китоб** yoki **kitoblarimdan** deb yozib ko‘ring. Izohlar va misollar o‘zbek tilida, lotin yozuvida berilgan.

[Google Play](https://play.google.com/store/apps/details?id=uz.shukurov.izohlilugat) · [iPhone va iPad](ios/README.md) · [Lug‘at manbalari](docs/lexicon.md) · [Sinov natijalari](docs/testing.md) · [Yordam](docs/support.md) · [Maxfiylik siyosati](docs/privacy.md)

<p>
  <img src="screenshots/android-search.png" height="366" alt="Android telefonida kitob so‘zini qidirish">
  <img src="screenshots/android-reader.png" height="366" alt="Bahor so‘zining izohlari va misollar">
  <img src="screenshots/android-saved.png" height="366" alt="Tungi rejimdagi saqlangan so‘zlar">
  <img src="screenshots/iphone-search.png" height="366" alt="iPhone telefonida kirill yozuvida qidirish">
</p>

## Lug‘atdan foydalanish

- **Qidiruv.** So‘zlarni lotin yoki kirill yozuvida kiriting. Turli apostrof belgilaridan foydalanish mumkin. So‘z topilmasa, lug‘at imlosi yaqin so‘zlarni yoki so‘zning asosiy shaklini taklif qiladi.
- **Matndan olingan so‘zlar.** Masalan, `«китоб»` deb qidirsangiz, **kitob** chiqadi. `ўқийман` uchun lug‘at **o‘qimoq** so‘zini taklif qiladi. `aytaman` deb yozsangiz, natijalar boshida **aytmoq** ko‘rinadi.
- **Ma’nolar.** Bir xil yoziladigan so‘zlarni izohiga qarab ajrating. Masalan, “xat yozmoq” va “dasturxon yozmoq” ma’nolarini alohida saqlash mumkin.
- **Iboralar.** `ko‘zingga qara` yoki `кўзингга қара` deb yozing. Natijada iboraning izohi ko‘rinadi. Uni tanlasangiz, **ko‘z** maqolasining shu ibora keltirilgan joyi ochiladi.
- **O‘qish.** Alifbodan harf tanlang, uzun izoh ichidan so‘z qidiring yoki kerakli ma’noga o‘ting. Izoh ichida `kitób` yoki `китоб` deb qidirsangiz, **kitob** ham topiladi. Matn o‘lchami, tungi rejim va ro‘yxatdagi qisqa izohlarni sozlang.
- **Xatcho‘plar va tarix.** Saqlangan so‘zlar hamda oxirgi ko‘rilgan 200 ta maqola orasidan qidiring. Bu ro‘yxatlarni alohida tozalash mumkin.
- **Boshqa ilovalar.** Izohni nusxalang yoki ulashing. Android 6 va undan yangi tizimlarda matn tanlash menyusidagi “Izohli lug‘atdan izlash” buyrug‘idan foydalaning.
- **Tashqi klaviatura.** Android qurilmasida `Ctrl+1`, `Ctrl+2` va `Ctrl+3` tugmalari bilan **Lug‘at**, **Saqlangan** va **Tarix** bo‘limlariga o‘ting. Har bir bo‘lim oxirgi qidiruvni eslab qoladi. `Ctrl+L` qidiruv maydonini tanlaydi, `Ctrl+F` ochiq izohdan so‘z izlaydi, `Ctrl+D` xatcho‘p qo‘yadi yoki uni olib tashlaydi. iPhone va iPad qurilmalarida [⌘ tugmasidan foydalaning](ios/README.md#keyboard-shortcuts).

<p>
  <img src="screenshots/android-tablet.png" width="68%" alt="Android planshetida yonma-yon ochilgan so‘zlar ro‘yxati va izoh">
  <img src="screenshots/ipad-reader.png" width="26.5%" alt="iPad ekranida tanlangan so‘z va uning ma’nolari">
</p>

## Xatcho‘plar va tarix

**Tarix** bo‘limida siz ko‘rgan so‘nggi 200 ta lug‘at maqolasi saqlanadi. Tarixni o‘chirish uchun shu bo‘limdagi **Tozalash** tugmasini bosing va tanlovingizni tasdiqlang. Xatcho‘plar **Saqlangan** bo‘limida qoladi. Ularni ham olib tashlash uchun o‘sha bo‘limni alohida tozalang.

Ilova xatcho‘plar, tarix va sozlamalarni qurilmangizda saqlaydi. Bu ma’lumotlar ilova ishlab chiquvchisiga yuborilmaydi. Qurilmangiz sozlamalariga qarab, [Android](https://developer.android.com/identity/data/autobackup) yoki [iCloud](https://support.apple.com/en-us/108770) ularni zaxira nusxasiga qo‘shishi mumkin. Yangi qurilmaga o‘tganda eski qurilmadagi ilovani o‘chirishdan oldin xatcho‘plaringiz tiklanganini tekshiring.

## Lug‘at tarkibi

Ushbu versiyada **32 662 ta lug‘at maqolasi** va **31 734 ta alohida yozilish shakli** bor. Ayrim so‘zlar bir xil yozilsa ham, alohida maqolalarda berilgan. Qidiruv 12 908 ta qo‘shimcha yozilish variantini ham taniydi.

Masalan, **ogirlik** deb yozsangiz, **og‘irlik** va **o‘g‘irlik** so‘zlari ko‘rinadi. Qidiruvda **ş**, **ç**, **ö** va **ğ** harflarini ham ishlatish mumkin.

Ilova “O‘zbekiston milliy ensiklopediyasi” Davlat ilmiy nashriyoti chop etgan “O‘zbek tilining izohli lug‘ati”ning bir qismini va qo‘shimcha izohlarni o‘z ichiga oladi. [Manbalar va tahrirlar](docs/lexicon.md) bo‘limida matn qanday tiklangani va tekshirilgani bayon etilgan. Xato topsangiz, so‘z, tegishli jumla va tuzatish uchun manbani [loyiha sahifasida](https://github.com/jasurshukurov/izohli_lugat/issues) ko‘rsating.

Ilovani Jasurbek (Jasur) Shukurov 2017-yil dekabrda O‘zbekiston yoshlar ittifoqi bilan hamkorlikda yaratgan.

## Build and test

Both apps bundle the same SQLite file. Search, reading, bookmarks and history work offline. No account, advertising or analytics service is required. Device backup settings may carry personal lists and preferences to a new device.

### Android

Use JDK 21, Android SDK Platform 37 and Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory or configure it in a local `local.properties` file. Use the checked-in Gradle wrapper.

```sh
./gradlew testDebugUnitTest lintDebug lintRelease assembleDebug bundleRelease
```

Run `./gradlew connectedDebugAndroidTest` with a dedicated test emulator. The app supports Android 5.0 and later. The release bundle is unsigned until signed with the app’s Play upload key. Keep signing credentials outside the repository. See [verification and release checks](docs/testing.md).

### iPhone and iPad

Open [IzohliLugat.xcodeproj](ios/IzohliLugat.xcodeproj) in Xcode and select the shared `IzohliLugat` scheme. The app targets iOS and iPadOS 15 or later. The [iOS instructions](ios/README.md) cover Simulator, device builds, tests and keyboard shortcuts.

### Dictionary checks

Use Python 3.10 or newer and JDK 21. The suite checks every Android meaning number, jump target and preview against the dictionary. When `swiftc` is available it also checks the iOS spelling rules and reader highlights. On macOS the Swift checks include the full set of meanings and previews. Source verification requires the [two historical Git commits](docs/lexicon.md#source-material).

```sh
python3 tools/lexicon.py
python3 -m unittest discover -s tools
python3 tools/lexicon.py --verify-sources
```

The repository includes the [GNU GPL v3 license](LICENSE). See [dictionary provenance](docs/lexicon.md) for the underlying texts and editorial sources.
