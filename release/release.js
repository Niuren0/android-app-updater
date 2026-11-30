const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const readline = require('node:readline');
const { execSync } = require('node:child_process');

// Run from the app's project root: node <path>/release.js <kategori>
const ROOT = process.cwd();
const CONFIG_PATH = path.join(ROOT, 'release.config.json');
const ENV_PATH = path.join(ROOT, '.env');

function fail(message) {
    console.error(`Hata: ${message}`);
    process.exit(1);
}

function loadEnvFile() {
    if (!fs.existsSync(ENV_PATH)) return;
    fs.readFileSync(ENV_PATH, 'utf8').split(/\r?\n/).forEach(line => {
        const match = line.match(/^([A-Za-z_0-9]+)=(.*)$/);
        if (!match) return;
        let value = match[2].trim();
        if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
            value = value.slice(1, -1);
        }
        if (!process.env[match[1]]) process.env[match[1]] = value;
    });
}

function loadConfig() {
    if (!fs.existsSync(CONFIG_PATH)) fail('release.config.json bulunamadı.');

    let config;
    try {
        config = JSON.parse(fs.readFileSync(CONFIG_PATH, 'utf8'));
    } catch (e) {
        fail(`release.config.json okunamadı: ${e.message}`);
    }

    for (const key of ['name', 'folder', 'description', 'supabaseHost', 'apkBaseName', 'moduleDir']) {
        if (typeof config[key] !== 'string' || !config[key].trim()) {
            fail(`release.config.json içinde "${key}" alanı eksik.`);
        }
    }
    if (!/^[a-z0-9][a-z0-9-]*$/.test(config.folder)) {
        fail(`"folder" sadece küçük harf, rakam ve tire içermeli. Bulunan: "${config.folder}"`);
    }
    if (!Array.isArray(config.categories) || config.categories.length === 0) {
        fail('release.config.json içinde "categories" bir dizi olmalı.');
    }

    config.expectedCertSha256 = (config.expectedCertSha256 || '').toLowerCase();
    return config;
}

function readGradle(config) {
    const gradlePath = path.join(ROOT, config.moduleDir, 'build.gradle.kts');
    if (!fs.existsSync(gradlePath)) fail(`${config.moduleDir}/build.gradle.kts bulunamadı.`);
    const content = fs.readFileSync(gradlePath, 'utf8');

    const pick = patterns => {
        for (const pattern of patterns) {
            const match = content.match(pattern);
            if (match) return match[1];
        }
        return null;
    };

    const versionName = pick([/val\s+appVersionName\s*=\s*"([^"]+)"/, /versionName\s*=\s*"([^"]+)"/]);
    const versionCode = pick([/val\s+appVersionCode\s*=\s*(\d+)/, /versionCode\s*=\s*(\d+)/]);
    const appId = pick([/applicationId\s*=\s*"([^"]+)"/]);
    const minSdk = pick([/minSdk\s*=\s*(\d+)/]);

    if (!versionName || !versionCode || !appId || !minSdk) {
        fail('build.gradle.kts içinden versionName, versionCode, applicationId veya minSdk okunamadı. Değerleri sabit sayı/metin olarak yazdığından emin ol.');
    }

    return {
        versionName,
        versionCode: parseInt(versionCode, 10),
        appId,
        minSdk: parseInt(minSdk, 10)
    };
}

function findTool(toolName) {
    const isWin = process.platform === 'win32';
    const exeName = isWin ? `${toolName}.exe` : toolName;
    const batName = isWin ? `${toolName}.bat` : toolName;

    try {
        const cmd = isWin ? `where ${toolName}` : `which ${toolName}`;
        const found = execSync(cmd, { stdio: ['pipe', 'pipe', 'ignore'] }).toString().split(/\r?\n/)[0].trim();
        if (found && fs.existsSync(found)) return found;
    } catch (e) {}

    const sdkRoot = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT;
    if (!sdkRoot) return null;

    const buildToolsDir = path.join(sdkRoot, 'build-tools');
    if (!fs.existsSync(buildToolsDir)) return null;

    const versions = fs.readdirSync(buildToolsDir, { withFileTypes: true })
        .filter(d => d.isDirectory())
        .map(d => d.name)
        .sort((a, b) => {
            const pa = a.split('.').map(Number);
            const pb = b.split('.').map(Number);
            for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
                const diff = (pb[i] || 0) - (pa[i] || 0);
                if (diff) return diff;
            }
            return 0;
        });

    for (const version of versions) {
        for (const candidate of [
            path.join(buildToolsDir, version, exeName),
            path.join(buildToolsDir, version, batName)
        ]) {
            if (fs.existsSync(candidate)) return candidate;
        }
    }
    return null;
}

async function promptUser(question) {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
    return new Promise(resolve => rl.question(question, answer => {
        rl.close();
        resolve(answer.trim().toLowerCase());
    }));
}

async function main() {
    loadEnvFile();
    console.log('--- Yayın Betiği ---');

    const config = loadConfig();
    const storageBase = `https://${config.supabaseHost}/storage/v1/object/public/releases/${config.folder}`;
    const uploadBase = `https://${config.supabaseHost}/storage/v1/object/releases/${config.folder}`;

    const rawCategory = process.argv[2];
    const category = rawCategory ? rawCategory.trim().toLowerCase() : '';
    if (!config.categories.includes(category)) {
        console.error(`Hata: Geçersiz veya eksik kategori '${rawCategory || ''}'.`);
        console.error(`İzin verilen kategoriler: ${config.categories.join(', ')}`);
        console.error('Kullanım: node release.js <kategori>');
        process.exit(1);
    }

    const gradle = readGradle(config);
    console.log(`Proje: ${config.name} | Klasör: ${config.folder} | Sürüm: ${gradle.versionName} (${gradle.versionCode})`);

    const latestJsonUrl = `${storageBase}/latest.json`;
    let remoteVersionCode = 0;
    try {
        console.log(`Uzak latest.json kontrol ediliyor: ${latestJsonUrl}`);
        const res = await fetch(latestJsonUrl, { cache: 'no-store' });
        if (res.status === 200) {
            const remote = await res.json();
            remoteVersionCode = remote.versionCode || 0;
            console.log(`Uzak versiyon kodu: ${remoteVersionCode}`);
        } else if (res.status === 400 || res.status === 404) {
            console.log(`Uzak latest.json bulunamadı (HTTP ${res.status}), uzak versiyon kodu 0 kabul ediliyor.`);
        } else {
            fail(`Uzak latest.json alınamadı (HTTP ${res.status} ${res.statusText}). İşlem iptal edildi.`);
        }
    } catch (e) {
        fail(`Uzak sunucuya erişilemedi: ${e.message}`);
    }

    if (gradle.versionCode <= remoteVersionCode) {
        fail(`Uygulama versiyon kodu (${gradle.versionCode}), uzak versiyon kodundan (${remoteVersionCode}) büyük olmalı. build.gradle.kts içinde versiyonu artır.`);
    }

    const apkFilename = `${config.apkBaseName}-${gradle.versionName}.apk`;
    const apkPath = path.join(ROOT, config.moduleDir, 'build', 'outputs', 'apk', 'release', apkFilename);
    if (!fs.existsSync(apkPath)) {
        fail(`APK bulunamadı: ${apkPath}\nAndroid Studio'dan Build > Generate Signed Bundle / APK > APK > release ile release build al.`);
    }
    if (apkFilename.toLowerCase().includes('unsigned')) {
        fail('APK dosya adı "unsigned" içeremez, imzalı bir APK olmalı.');
    }
    console.log(`APK bulundu: ${apkPath}`);

    const ageMinutes = (Date.now() - fs.statSync(apkPath).mtimeMs) / 60000;
    if (ageMinutes > 30) {
        const answer = await promptUser(`Bu APK ${Math.round(ageMinutes)} dakika önce üretilmiş, yeniden build aldın mı? (y/N): `);
        if (answer !== 'y') {
            console.log('İşlem iptal edildi.');
            process.exit(0);
        }
    }

    const aapt2 = findTool('aapt2');
    if (!aapt2) fail('aapt2 bulunamadı. ANDROID_HOME tanımlı mı ve build-tools kurulu mu kontrol et.');

    const badging = execSync(`"${aapt2}" dump badging "${apkPath}"`, { stdio: 'pipe' }).toString();
    const apkVersionCode = parseInt((badging.match(/versionCode='(\d+)'/) || [])[1], 10);
    const apkVersionName = (badging.match(/versionName='([^']+)'/) || [])[1];
    if (apkVersionCode !== gradle.versionCode || apkVersionName !== gradle.versionName) {
        fail(`APK içindeki versiyon (${apkVersionName} / ${apkVersionCode}), build.gradle.kts'deki (${gradle.versionName} / ${gradle.versionCode}) ile uyuşmuyor. Build'i yeniden al.`);
    }
    console.log('APK iç versiyonu build.gradle.kts ile eşleşiyor.');

    const apksigner = findTool('apksigner');
    if (!apksigner) fail('apksigner bulunamadı. ANDROID_HOME tanımlı mı ve build-tools kurulu mu kontrol et.');

    let verifyOutput;
    try {
        verifyOutput = execSync(`"${apksigner}" verify --print-certs "${apkPath}"`, { stdio: 'pipe' }).toString();
    } catch (e) {
        fail(`APK imza doğrulaması başarısız: ${e.message}`);
    }

    const digestMatch = verifyOutput.match(/SHA-256 digest:\s*([a-fA-F0-9]{64})/i);
    const signerDigest = digestMatch ? digestMatch[1].toLowerCase() : '';

    if (!config.expectedCertSha256) {
        console.log(`Sertifika SHA-256 özeti: ${signerDigest || 'bulunamadı'}`);
        fail('release.config.json içinde "expectedCertSha256" boş. Yukarıdaki değeri bu alana yazıp tekrar çalıştır.');
    }
    if (signerDigest !== config.expectedCertSha256) {
        fail('Farklı bir keystore ile imzalanmış. Mevcut kullanıcılar bu sürümü güncelleyemez.');
    }
    console.log('İmza sertifikası doğrulandı.');

    const fileBuffer = fs.readFileSync(apkPath);
    const sha256 = crypto.createHash('sha256').update(fileBuffer).digest('hex');

    const now = new Date();
    const releaseDate = [
        now.getFullYear(),
        String(now.getMonth() + 1).padStart(2, '0'),
        String(now.getDate()).padStart(2, '0')
    ].join('-');

    const manifest = {
        appId: gradle.appId,
        name: config.name,
        description: config.description,
        categories: [category],
        version: gradle.versionName,
        versionCode: gradle.versionCode,
        releaseDate,
        apkUrl: `${storageBase}/${apkFilename}`,
        sizeBytes: fileBuffer.length,
        sha256,
        minSdk: gradle.minSdk
    };

    console.log('\n--- Yayın Manifest JSON ---');
    console.log(JSON.stringify(manifest, null, 2));
    console.log('---------------------------\n');

    if ((await promptUser('Bu sürümü yüklemek istiyor musunuz? (y/N): ')) !== 'y') {
        console.log('Yayın yüklemesi iptal edildi.');
        process.exit(0);
    }

    const serviceKey = process.env.SUPABASE_SERVICE_ROLE_KEY;
    if (!serviceKey || serviceKey === 'your_service_role_key_here') {
        fail('SUPABASE_SERVICE_ROLE_KEY tanımlı değil. PowerShell: $env:SUPABASE_SERVICE_ROLE_KEY = "anahtar"');
    }

    const authHeaders = {
        'Authorization': `Bearer ${serviceKey}`,
        'apikey': serviceKey,
        'x-upsert': 'true'
    };

    console.log(`APK yükleniyor: ${uploadBase}/${apkFilename}`);
    const apkRes = await fetch(`${uploadBase}/${apkFilename}`, {
        method: 'POST',
        headers: { ...authHeaders, 'cache-control': 'max-age=3600', 'Content-Type': 'application/vnd.android.package-archive' },
        body: fileBuffer
    });
    if (!apkRes.ok) {
        fail(`APK yüklenemedi: ${apkRes.status} ${apkRes.statusText} - ${await apkRes.text()}`);
    }
    console.log('APK yüklendi.');

    console.log(`latest.json yükleniyor: ${uploadBase}/latest.json`);
    const jsonRes = await fetch(`${uploadBase}/latest.json`, {
        method: 'POST',
        headers: { ...authHeaders, 'cache-control': 'max-age=60', 'Content-Type': 'application/json' },
        body: JSON.stringify(manifest, null, 2)
    });
    if (!jsonRes.ok) {
        fail(`latest.json yüklenemedi: ${jsonRes.status} ${jsonRes.statusText} - ${await jsonRes.text()}. APK yüklendi ama manifest güncellenmedi.`);
    }
    console.log('latest.json yüklendi.');

    console.log('\n=== YAYIN BAŞARILI ===');
    console.log(`APK URL: ${storageBase}/${apkFilename}`);
    console.log(`Manifest URL: ${storageBase}/latest.json`);
    console.log('Önbellek 1 saate kadar gecikebilir.');
    console.log('========================\n');
}

main().catch(err => {
    console.error('Beklenmeyen hata:', err);
    process.exit(1);
});