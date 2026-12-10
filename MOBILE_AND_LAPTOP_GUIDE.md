# Daak: ল্যাপটপ আর মোবাইল দুই জায়গা থেকে কাজ ও APK বিল্ডের গাইড

## এক নজরে পুরো ব্যবস্থা

| কোথায় | কী |
|---|---|
| কোড কোথায় থাকে | GitHub: `https://github.com/canvahme-cell/DaaK` (Public: কোড আর APK যে কেউ দেখতে ও নামাতে পারে) |
| ল্যাপটপের ফোল্ডার | `G:\Antigravity\bd-lookup-app\android-dialer` |
| মোবাইল | Claude অ্যাপ → **Code** ট্যাব → `canvahme-cell/DaaK` বেছে নিন |
| APK কোথা থেকে নামাবেন | `https://github.com/canvahme-cell/DaaK/releases` |

**মূল নিয়ম:** GitHub হলো আসল কপি। ল্যাপটপ আর মোবাইল দুটোই কাজ শুরুর আগে GitHub থেকে সর্বশেষ কোড নেয়, আর কাজ শেষে GitHub এ ফেরত পাঠায়। ফলে দুই জায়গার কাজে ঝামেলা লাগে না।

- মোবাইলের Claude সবসময় **নিজের আলাদা branch** এ কাজ করে, `main` এ সরাসরি হাত দেয় না। কাজ শেষ হলে আপনি বললে সেটা `main` এ merge হয়।
- GitHub এ কোড গেলেই GitHub নিজে **সাইন করা APK** বানায় (প্রায় ৫-১০ মিনিট লাগে):
  - `main` থেকে বানানো APK → Releases পেজে সবার উপরে **Latest** লেখা থাকবে
  - অন্য branch থেকে বানানো APK → Releases পেজে **test-build** নামে থাকবে (টেস্ট করার জন্য)
- ল্যাপটপে বানানো APK আর GitHub এ বানানো APK একই key দিয়ে সাইন হয়, তাই একটার উপর আরেকটা আপডেট হিসেবে ইনস্টল হবে। যেটা নতুন বানানো, সেটার ভার্শন নম্বর সবসময় বড় হবে।

---

## একবারই করতে হবে এমন কাজ (আপনার দায়িত্ব)

### ধাপ ১: repo Public না Private? (হয়ে গেছে: এখন Public)
- **Public** হলে GitHub এর বিল্ড পুরোপুরি ফ্রি আর সীমাহীন। তবে কোড আর APK যে কেউ দেখতে ও নামাতে পারে। তাই repo Public থাকা অবস্থায় GitHub এ বানানো APK তে live caller-ID lookup এর গোপন key বসানো হয় **না**। ফলে ওই APK এ অনলাইনে কলারের নাম দেখাবে না, বাকি সব (অফলাইন কলার আইডি, ডায়ালার, ব্লকিং…) চলবে।
- ল্যাপটপে `build-release.ps1` দিয়ে বানানো APK তে live lookup সবসময় থাকে।
- পরে কখনো repo **Private** করলে GitHub এর APK তেও live lookup নিজে থেকেই আবার চালু হবে (key গুলো GitHub Secrets এ রাখা আছে)। কিন্তু `canvahme-cell` এর Private repo এর ফ্রি বিল্ড কোটা শেষ হয়ে যাওয়ায় তখন বিল্ড আবার আটকে যেতে পারে।

### ধাপ ২: সাইনিং key বানানো আর GitHub এ রাখা (ল্যাপটপে, একটা কমান্ড)
APK ফোনে ইনস্টল করতে হলে সেটা একটা গোপন key দিয়ে সাইন করা থাকতে হয়। এই key আমি নিজে বানাই না বা GitHub এ বসাই না, কারণ এতে পাসওয়ার্ড লাগে। নিচের স্ক্রিপ্টটা আপনি নিজে চালাবেন, বাকিটা স্ক্রিপ্ট করে দেবে।

PowerShell খুলে এটা চালান:
```powershell
powershell -ExecutionPolicy Bypass -File G:\Antigravity\bd-lookup-app\android-dialer\tools\setup-release-signing.ps1
```
স্ক্রিপ্ট যা করবে:
- নিজে থেকে শক্ত একটা পাসওয়ার্ড বানিয়ে key তৈরি করবে: `C:\Users\hmemr\.daak-keys\daak-release.jks`
- GitHub লগইন চাইলে **canvahme-cell** দিয়ে লগইন করবেন (GitHub.com → HTTPS → Yes → Login with a web browser → স্ক্রিনে দেখানো কোড ব্রাউজারে বসাবেন)। শুধু repo এর মালিকই গোপন key সেভ করতে পারে, তাই এটা লাগে।
- key আর পাসওয়ার্ড GitHub এর **Secrets** এ রেখে দেবে (এগুলো কেউ দেখতে পায় না, শুধু বিল্ডের সময় কাজে লাগে)।
- জিজ্ঞেস করবে, live caller-ID lookup এর সেটিংস GitHub এ রাখবে কিনা। **Y** দিলে repo Private থাকা অবস্থায় GitHub এ বানানো APK তেও অনলাইনে কলারের নাম দেখাবে। Public থাকা অবস্থায় এগুলো কখনো ব্যবহার করা হয় না।
- শেষে প্রথম সাইন করা বিল্ডটা নিজেই চালু করে দেবে।

> ⚠️ **খুব জরুরি:** `C:\Users\hmemr\.daak-keys` ফোল্ডারটা Google Drive বা পেনড্রাইভে ব্যাকআপ রাখুন। এই key হারালে ফোনে থাকা অ্যাপ আর কখনো আপডেট করা যাবে না, আনইনস্টল করে নতুন করে বসাতে হবে।

> ℹ️ **একবারের জন্য আনইনস্টল লাগবে:** আপনার ফোনে এখন যে Daak আছে সেটা অন্য (debug) key দিয়ে সাইন করা। নতুন key এর প্রথম APK বসানোর আগে অ্যাপের ভেতর থেকে Shield backup export করে রাখুন, তারপর পুরনোটা আনইনস্টল করে নতুনটা ইনস্টল করুন। এর পর থেকে সব আপডেট সরাসরি উপরে বসবে।

### ধাপ ৩: Claude মোবাইল অ্যাপকে DaaK repo দেখার অনুমতি দেওয়া
1. ব্রাউজারে খুলুন: `https://github.com/apps/claude/installations/new`
2. **canvahme-cell** অ্যাকাউন্ট বেছে নিন → **Only select repositories** → **DaaK** → **Install**।
3. `https://claude.ai/code` এ গিয়ে দেখুন repo তালিকায় `canvahme-cell/DaaK` আছে কিনা। না থাকলে claude.ai তে GitHub কানেক্ট করুন। (Claude এ যদি `hmemran121` দিয়ে GitHub কানেক্ট করা থাকে, তাহলে repo দেখা যাবে না। সেক্ষেত্রে `https://github.com/canvahme-cell/DaaK/settings/access` → **Add people** → `hmemran121` যোগ করুন, তারপর hmemran121 এর ইমেইলে আসা invitation **Accept** করুন।)
4. ফোনে Claude অ্যাপ → **Code** ট্যাব → repo `canvahme-cell/DaaK` → branch `main`।

### ধাপ ৪: মোবাইলের Claude যেন অ্যাপ কম্পাইল করতে পারে (ঐচ্ছিক, কিন্তু ভালো)
মোবাইলের Claude একটা ক্লাউড কম্পিউটারে চলে। সেখানে Android SDK নামানোর জন্য `dl.google.com` সাইটের অনুমতি লাগে:
1. `https://claude.ai/code` → উপরে environment নাম (যেমন **Default**) → সেটিংস (⚙️ / Edit)।
2. **Network access**: **Limited** রেখে **Allowed domains** ঘরে লিখুন: `dl.google.com` → Save।

এটা না করলেও চলবে: তখন মোবাইলের Claude নিজে কম্পাইল না করে কোড GitHub এ পাঠাবে, আর GitHub বিল্ড করে দেবে।

---

## প্রতিদিনের কাজ

### মোবাইল থেকে আপডেট করে APK নেওয়া
1. Claude অ্যাপ → Code → `canvahme-cell/DaaK` → যা বদলাতে চান বাংলায় লিখুন।
2. কাজ শেষে Claude নিজের branch এ পুশ করবে। পুশ হলেই GitHub একটা টেস্ট APK বানাবে।
3. ৫-১০ মিনিট পর `https://github.com/canvahme-cell/DaaK/releases` খুলুন → **test-build** → `Daak-....apk` ট্যাপ করে নামান → ইনস্টল করুন।
4. সব ঠিক থাকলে Claude কে বলুন: **"PR বানাও আর main এ merge করো"** (অথবা Changes কার্ডে **Create PR** চাপুন, তারপর GitHub এ **Merge pull request**)। main এ merge হলে **Latest** রিলিজ বানানো হবে।

### ল্যাপটপ থেকে কাজ
- Claude Code ডেস্কটপে এই ফোল্ডারটা খুলে কাজ করুন: `G:\Antigravity\bd-lookup-app\android-dialer`। এই ফোল্ডারে থাকা `CLAUDE.md` এ নিয়ম লেখা আছে, তাই Claude কাজ শুরুর আগে নিজেই GitHub থেকে সর্বশেষ কোড আনবে আর শেষে পুশ করবে।
- নিজে নিজে বিল্ড করতে চাইলে:
  ```powershell
  powershell -ExecutionPolicy Bypass -File G:\Antigravity\bd-lookup-app\android-dialer\tools\build-release.ps1
  ```
  APK পাবেন `android-dialer\dist` ফোল্ডারে। USB দিয়ে ফোন লাগানো থাকলে শেষে `-Install` যোগ করুন, সরাসরি ফোনে বসে যাবে।
- GitHub দিয়েও ল্যাপটপ থেকে বিল্ড করানো যায়: `https://github.com/canvahme-cell/DaaK/actions` → **Android release APK** → **Run workflow** → branch বেছে নিয়ে **Run workflow**।

### কোড না বদলে নতুন APK চাইলে (মোবাইল বা ল্যাপটপ থেকে)
`https://github.com/canvahme-cell/DaaK/actions/workflows/android-release.yml` → **Run workflow** → branch বেছে নিন → **Run workflow**।

### কনফ্লিক্ট এড়ানোর ৩টা সহজ নিয়ম
1. ল্যাপটপে কাজ শেষ হলে **commit + push** না করে উঠবেন না (Claude কে বলুন "commit করে push করো")। ল্যাপটপে রয়ে যাওয়া কাজ মোবাইল দেখতে পায় না।
2. একই ফাইলে একসাথে দুই জায়গা থেকে কাজ না করাই ভালো। করলেও সমস্যা নেই: PR এ "conflict" দেখালে যেকোনো Claude কে বলুন "conflict ঠিক করো"।
3. মোবাইলের কাজ main এ merge হওয়ার পর ল্যাপটপে কাজ শুরু করলে Claude নিজেই সর্বশেষ কোড টেনে আনবে।

---

## সমস্যা হলে
| সমস্যা | সমাধান |
|---|---|
| Releases এ নতুন APK আসেনি | `https://github.com/canvahme-cell/DaaK/actions` এ লাল ❌ থাকলে সেটা খুলে Claude কে লিংক দিন, বলুন "বিল্ড ঠিক করো"। |
| Actions এ হলুদ ⚠️ লেখা "No signing key" | ধাপ ২ এর স্ক্রিপ্ট এখনো চালানো হয়নি। |
| ফোনে "App not installed" | ফোনের Daak অন্য key দিয়ে সাইন করা। backup নিয়ে আনইনস্টল করে আবার বসান (শুধু প্রথমবার)। |
| মোবাইলের Claude বলছে Android SDK নামাতে পারছে না | ধাপ ৪ করুন। |
| GitHub এর ফ্রি বিল্ড সময় | Public repo তে বিল্ড ফ্রি আর সীমাহীন। Private করলে মাসে মাত্র ২০০০ মিনিট ফ্রি, আর `canvahme-cell` এর এই মাসের কোটা প্রায় শেষ। |
| GitHub এর APK এ অনলাইনে কলারের নাম আসছে না | repo Public থাকলে এটাই স্বাভাবিক (ধাপ ১ দেখুন)। live lookup লাগলে ল্যাপটপের APK ব্যবহার করুন। |
