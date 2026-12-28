<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Secondpost" width="340">
</picture>

**Müşterileri olan biteni öğrenmek isteyen şirketler için webhook teslimatı. Kabul edilen her olay en az bir kez ulaşır, sorunlu bir uç nokta diğerlerini yavaşlatmaz.**

[English](README.md) | Türkçe

[![CI](https://github.com/ayberkaarda/Secondpost/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Secondpost/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/overview.png" alt="Secondpost konsolu: dört saat sonra kapatılacak bir uç nokta, hata iletisi ve son 24 saati, diğer iki uç nokta ve teslimat günlüğü" width="900">

</div>

> **Ön sürüm.** Altı fazın tamamı bitti ve entegrasyon, hata, yük ve tarayıcı testleriyle doğrulandı. Henüz etiketli bir sürüm yok. Ayrıntı: [Proje durumu](#proje-durumu).

**Sorun.** Bir fatura ödenir ve üç müşteri bunu kendi sunucusunda duymak ister. Birinin sunucusu bütün gece kapalıdır. Biri her isteği alır ama hiç yanıt vermez. Biri sizin iç ağınıza çıkan bir adres vermiştir. O sırada servisiniz yeniden başlar, biri de geçen salı tam olarak ne gönderildiğini sorar. Secondpost olayı bir kez alır ve gerisini halleder. Ne olduğunu gösteren bir konsolu da var.

**Göz atmaya değer:**

- **Olaylar gelirken her şey öldürülüyor.** Her pull request'te bir test, istekleri gönderen programı, sunucuyu, RabbitMQ'yu ve PostgreSQL'i `SIGKILL` ile sonlandırır, Redis'i durdurur, sonra şirkete söylenenle uç noktaya ulaşanı karşılaştırır ([rapor](docs/benchmarks.md#killing-everything-in-turn)).
- **Kötü komşu bir şeyi değiştirmiyor.** Bir uç nokta takılıyor, biri 500 yanıtı veriyor, yanlarındaki sağlıklı uç nokta mesajlarını eskisi gibi alıyor. Koruma olmadan saniyelerce bekliyor ([rapor](docs/benchmarks.md#one-bad-endpoint-next-to-a-healthy-one)).
- **Yabancılarla konuşan program hiçbir şey bilmiyor.** Ne veritabanı parolası ne imza anahtarı var, ikisine de çıkan bir ağı yok ([ADR-0003](docs/adr/0003-a-carrier-without-secrets.md)).
- **Adresler bağlantı kurulurken denetleniyor.** Arada anlamı değişen bir alan adı hiçbir yere çıkmaz ([ADR-0007](docs/adr/0007-no-requests-into-our-own-network.md)).
- **Kiracıları veritabanı ayırıyor.** Unutulan bir koşul her şeyi değil, hiçbir şeyi bulur ([ADR-0004](docs/adr/0004-tenants-are-kept-apart-by-the-database.md)).
- **Zaman çizelgesi bir kuyruk değil, bir tablo.** Bekleyen her şey görülebilir, değiştirilebilir, bekletilebilir ve iptal edilebilir ([ADR-0001](docs/adr/0001-the-schedule-lives-in-postgresql.md)).

## Özellikler

- **Olay bir kez, teslimat çok.** Her olay, türüne abone olan bütün uç noktalara gider. Aynı isteği yinelemek, eşsizlik anahtarı sayesinde zararsızdır.
- **Yaklaşık altı saatte yedi deneme.** Sonrasına bir insan karar verir.
- **Yeniden gönderme.** Tek bir teslimat ya da bir uç nokta için belirli bir zaman aralığında başarısız olan her şey, aynı mesaj numarasıyla.
- **İmzalar.** [Standard Webhooks](https://www.standardwebhooks.com) kurallarına uyar. Anahtar değişirken eskisi ve yenisi birlikte imzalar.
- **Sınırlar, adil sıra ve molalar.** Kimse başkasının uç noktasını beklemez.
- **72 saat boyunca başarısız olan uç nokta kapatılır.** Konsol bunu önceden gösterir, kapatılınca da bildirim gelir.
- **Teslimat günlüğü.** Her deneme, her yanıtın başı ve gönderilen başlıklar.
- **Konsol.** İlgi bekleyen uç noktayla başlar.
- **Metrikler, izler ve bir pano.** Tek bir iz, şirketin isteğinden uç noktanın yanıtına kadar uzanır.

Kapsam dışı: mesajlar arasında sıra, tam olarak bir kez teslim, olayları dönüştürme ve HTTP dışındaki alıcılar.

## Mimari

```mermaid
flowchart LR
  C["Şirket"]
  WEB["Konsol<br/>Vue"]
  subgraph inside["Sunucu (Spring Boot, istenen sayıda örnek)"]
    API["HTTP API<br/>anahtarlar, eşsizlik, günlük"]
    PLAN["Zaman çizelgesi<br/>kiralar, sıra, molalar"]
    RES["Sonuçlar<br/>denemeler, sağlık"]
  end
  PG[("PostgreSQL<br/>mesajlar, teslimatlar,<br/>denemeler, şifreli anahtarlar")]
  R[("Redis<br/>istek sayaçları")]
  Q[["RabbitMQ<br/>işler ve sonuçlar"]]
  W["Taşıyıcı<br/>adresleri denetler, sır bilmez"]
  E["Müşterilerin uç noktaları"]

  C -- olaylar --> API
  WEB --> API
  API --> PG
  API -. "olmayabilir" .-> R
  PG --> PLAN -- "imzalı işler" --> Q --> W -- POST --> E
  W -- sonuçlar --> Q --> RES --> PG
```

**Kritik yol: uç nokta mesajı aldı ama yanıtını kimse duymadı**

```mermaid
sequenceDiagram
  participant S as Sunucu
  participant DB as PostgreSQL
  participant W1 as Taşıyıcı 1
  participant E as Uç nokta
  participant W2 as Taşıyıcı 2
  S->>DB: teslimat SENDING, kira 10.01'e kadar
  S->>W1: 7f3 numaralı mesajın imzalı işi
  W1->>E: POST, Webhook-Id 7f3
  E-->>W1: 200
  Note over W1: haber veremeden öldürülür
  Note over W2: RabbitMQ işi ona yeniden verir
  W2->>E: POST, Webhook-Id 7f3
  Note over E: 7f3'ü tanır ve atlar
  E-->>W2: 200
  W2->>S: sonuç
  S->>DB: deneme, DELIVERED
```

Veri modeli ve ters gidebilecekler [docs/architecture.md](docs/architecture.md) dosyasında, kararların gerekçeleri [docs/adr/](docs/adr/) klasöründe. Belgeler İngilizcedir.

## Garantiler

| Söz | Neden tutulur |
|---|---|
| `202` alan hiçbir olay kaybolmaz | Olay ve her uç nokta için bir teslimat, yanıttan önce aynı işlemde kaydedilir ([ADR-0002](docs/adr/0002-an-event-and-its-deliveries-are-one-transaction.md)) |
| Uç nokta alana ya da denemeler bitene kadar gönderilir | Her iş süreli bir kiradır. Kimse haber vermezse teslimatın sırası yeniden gelir ([ADR-0001](docs/adr/0001-the-schedule-lives-in-postgresql.md)) |
| Alıcı, elinde olan bir mesajı tanıyabilir | Mesaj numarası ve gövde her denemede ve yeniden göndermede aynı kalır |
| Kimse mesaj uyduramaz | Numara, zaman ve gövde o uç noktanın anahtarıyla imzalanır. Anahtarlar şifreli saklanır ([ADR-0006](docs/adr/0006-signatures-and-sealed-secrets.md)) |
| Hiçbir kiracı bir başkasını göremez | PostgreSQL'de satır düzeyinde güvenlik, kiracıyı unutan sorgular için de geçerlidir |
| Redis olmadan da olaylar kabul edilir | Redis yalnızca istekleri sayar. 200 ms içinde yanıt vermezse kimse sınırlanmaz ([ADR-0009](docs/adr/0009-rate-limits-that-fail-open.md)) |

Bir mesaj iki kez ve gönderildiğinden farklı bir sırayla gelebilir. Uç nokta sahiplerinin ne yapması gerektiği [Receiving messages](docs/receiving.md) belgesinde yazıyor.

## Ekran görüntüleri

Örnek veriyle çalışan sistemden, görünmez bir tarayıcıyla alındı.

### Bir teslimat

Bütün denemeler, uç noktanın söylediği ve alıcının imzayı nasıl denetlediği.

![Yedi denemeden sonra başarısız olan bir teslimat, aradaki beklemeler, yanıt ve başlıklar](docs/images/delivery.png)

### Yeniden gönderme

![Teslimat yeniden gönderilmeden önceki onay penceresi](docs/images/replay-confirm.png)

Uç nokta onarıldı. Açık kalması için tek bir başarı yeter.

![Yeniden gönderilen teslimat ulaştı, uç nokta artık kapatılmayacak](docs/images/replayed.png)

### Bir uç nokta

![Adresi, son yanıtı, değişim sırasındaki iki imza anahtarı ve teslimatlarıyla bir uç nokta](docs/images/endpoint.png)

![Kapatılmış bir uç nokta ve onu yeniden açan düğme](docs/images/disabled.png)

### Her şey yolundayken

![Bütün uç noktalar sağlıklıyken konsol](docs/images/healthy.png)

![İlk olaydan önce konsol](docs/images/empty.png)

### Telefon

<p>
  <img src="docs/images/phone-overview.png" alt="Telefonda konsol" width="270">
  <img src="docs/images/phone-delivery.png" alt="Telefonda bir teslimat" width="270">
</p>

## Modüller

| Modül | İçerik |
|---|---|
| `domain` | Beklemeler, uç noktaların sağlığı, imzalar, genel adresler ve iki programın birbirine gönderdikleri. Yalnızca JDK'ya bağlıdır |
| `server` | API, zaman çizelgesi, sonuçlar ve teslimat günlüğü. Testler paketler arasında döngü olmadığını denetler |
| `carrier` | İstekleri gönderir. Yabancıların seçtiği adreslerle konuştuğu için ayrı bir süreçtir |
| `receiver` | Kopyalanabilecek bir imza denetleyicisi olan örnek uç nokta. Canlı ortamda gerekmez |
| `web` | Konsol. API tipleri [docs/openapi.json](docs/openapi.json) dosyasından üretilir, dosyanın güncelliğini bir test denetler |

## Teknolojiler

| Alan | Seçim |
|---|---|
| Dil | Java 25, TypeScript |
| Servis | Spring Boot 4.2, Spring Security, Resilience4j, `JdbcClient` ile açık SQL |
| Veri | PostgreSQL 18, Flyway, RabbitMQ 4, Redis 8 |
| Konsol | Vue 3, Vite, sade CSS |
| Gözlemlenebilirlik | Micrometer, OpenTelemetry, Grafana |
| Testler | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright, k6 |

## Hızlı başlangıç

**Gereksinim:** Docker ve Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Secondpost.git
cd Secondpost
docker compose up -d --build --wait web
```

http://localhost:3000 adresini açın ve `demo-admin-key-change-me-0123456789` ile girin. İçeride üç günlük örnek veri var. Bir uç nokta 500 yanıtı veriyor ve birkaç saat sonra kapatılacak. Onu onarın, sonra "Replay newest failure" düğmesine basın:

```sh
curl -X PUT 'http://localhost:8070/hooks/warehouse/answer?status=200' -H 'Content-Type: text/plain' --data ok
```

API http://localhost:8080 adresinde, belgeleri http://localhost:8080/docs adresindedir. Kendi olayınızı göndermek için:

```sh
curl -s localhost:8080/v1/messages \
  -H 'Authorization: Bearer demo-admin-key-change-me-0123456789' \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: payment-40719' \
  -d '{"type": "payment.succeeded", "data": {"payment": 40719, "amount": 20.00, "currency": "EUR"}}'
```

Yanıt `202` olur, mesajın numarasını ve kaç uç noktaya gideceğini söyler. Aynı istek yinelenirse `200` ile aynı mesaj döner ve hiçbir şey ikinci kez gönderilmez.

`docker compose down -v` her şeyi durdurur ve verileri siler.

## Gözlemlenebilirlik

```sh
SECONDPOST_TELEMETRY=true docker compose --profile observability up -d --build
```

http://localhost:3001 adresindeki Grafana'da Secondpost adlı bir pano vardır: en eski teslimatın ne kadar geciktiği, yanıt türüne göre istekler ve RabbitMQ'nun ne kadar sürede yanıt verdiği. Ölçümlerin anlamı [docs/architecture.md](docs/architecture.md#watching-it) dosyasında.

## Ölçümler

Saniyede 200 olay, 40 saniye boyunca bir kiracının üç uç noktasına gidiyor. Biri takılıyor, biri 500 yanıtı veriyor. Süreler sağlıklı olana ait, olayın kabulünden yanıtın gelmesine kadar:

| | p50 | p95 | p99 |
|---|---:|---:|---:|
| Bütün uç noktalar sağlıklı | 12 ms | 22 ms | 62 ms |
| İkisi sorunlu | 15 ms | 25 ms | 42 ms |
| İkisi sorunlu, sınırlar ve molalar kapalı | 10.054 ms | 15.105 ms | 15.120 ms |

<img src="docs/images/isolation.svg" alt="Üç koşunun her saniyesi için p99, logaritmik ölçekte" width="760">

Hata deneyinde saniyede 50 olay gelirken taşıyıcı, sunucu, RabbitMQ ve PostgreSQL öldürülüyor. Şirkete kabul edildiği söylenen 3.624 olayın tamamı uç noktaya ulaştı, onu iki kez.

Her şey tek bir masaüstü bilgisayarda çalıştı. Meşgul bir bilgisayarda süreler uzar. Yöntem, ölçümlerin ortaya çıkardıkları ve sınırları: [docs/benchmarks.md](docs/benchmarks.md).

## Testleri çalıştırma

```sh
./gradlew build                        # biçim, statik analiz, bütün testler; JDK 25 ve Docker ister
cd web && pnpm install
pnpm typecheck && pnpm lint && pnpm test && pnpm build
```

`scripts/smoke.sh` çalışan bir sistemi dışarıdan denetler, `load/failures.sh` olaylar gelirken sistemi öldürür, `load/isolation.sh` sağlıklı bir uç noktayı sorunlu olanların yanında ölçer.

## CI

Her pull request şu işlerden geçmek zorundadır:

| İş | Denetlenen |
|---|---|
| `build` | Uyarıları hata sayan Error Prone, biçim, gerçek PostgreSQL, RabbitMQ ve Redis ile birim, özellik ve entegrasyon testleri |
| `web` | API belgesiyle uyuşan tipler, lint, birim testleri, üretim derlemesi |
| `stack` | Compose sistemi dışarıdan: duman testi, erişilebilirlik denetimli tarayıcı testleri. Sonra her parça yük altında öldürülür ve ulaşanlar sayılır |
| `dependencies` | İki derlemenin kilitli bağımlılıklarındaki bilinen açıklar |

## Güvenlik notları

- `docker-compose.yml` içindeki parolalar, yönetici anahtarı ve imza anahtarlarını şifreleyen anahtar örnektir. Başka hiçbir yerde kullanmayın.
- Compose `http` adreslerine izin verir ve örnek uç noktaların kendi ağına çıkmasına göz yumar. Gerçek bir kurulumda `SECONDPOST_ALLOW_HTTP` ve `SECONDPOST_INTERNAL_HOSTS` boş bırakılır.
- Konsol API anahtarını sekmenin oturum deposunda tutar ([ADR-0010](docs/adr/0010-an-api-key-in-the-browser.md)). Kullanana gerekenden fazlasını yapabilen bir anahtar vermeyin.
- Servis, şemanın sahibi olmayan iki veritabanı rolüyle çalışır. Göçler ayrı bir süreçte, üçüncü bir rolle çalışır.
- Compose portları yalnızca yerel adreste açar.

## Proje durumu

| Faz | Kapsam | Durum |
|---|---|---|
| 1 | Kiracılar, anahtarlar, uç noktalar, olay kabulü, teslimat | Tamamlandı |
| 2 | Yeniden denemeler, teslimat günlüğü, yeniden gönderme | Tamamlandı |
| 3 | İmzalar, anahtar değişimi, kötü niyetli adresler | Tamamlandı |
| 4 | Sınırlar, molalar, adil sıra, kapatma, istek sınırı | Tamamlandı |
| 5 | Gözlemlenebilirlik, hata deneyleri, yük testleri | Tamamlandı |
| 6 | Konsol | Tamamlandı |

### Bilinen sınırlar

- Bir uç noktanın aynı anda 20 yeri vardır. Her yanıtı 100 ms sürüyorsa saniyede en fazla 200 mesaj alır, fazlası bekler.
- Denemelerin aralıkları bütün uç noktalar için aynıdır.
- İşler devredilirken RabbitMQ bağlantısı koparsa bir uç nokta kısa bir süre için yerinden fazla istek alabilir.
- Mesajlar ve denemeler sonsuza kadar saklanır. Eskileri silen bir şey henüz yok.
- Konsoldan uç nokta, olay türü ya da anahtar oluşturulamaz, API'den oluşturulabilir.
- Konsol yalnızca Chromium'da ve gerçek telefon yerine benzetilmiş dokunuşla denendi.

## Proje yapısı

```
domain/       çerçeveden bağımsız kurallar
server/       API, zaman çizelgesi, sonuçlar, göçler
carrier/      uç noktalarla konuşan program
receiver/     demo ve testler için örnek uç nokta
web/          konsol
deploy/       Grafana panosu
load/         yük testi ve hata deneyi
scripts/      örnek veri ve duman testi
docs/         mimari, ölçümler, kararlar
```

## Belgeler

| Belge | İçerik |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Parçalar, veri modeli, denemeler, ters gidebilecekler, metrikler |
| [docs/receiving.md](docs/receiving.md) | Uç nokta sahipleri için: imzalar, yinelenen mesajlar, anahtar değişimi |
| [docs/benchmarks.md](docs/benchmarks.md) | Yalıtım ve hata deneyleri: yöntem, sayılar ve ortaya çıkardıkları |
| [docs/adr/](docs/adr/) | Karar kayıtları |

## Katkı

Sorun bildirimlerine ve pull request'lere açığız. Önce yukarıdaki testleri çalıştırın. API değişikliği yeni bir `docs/openapi.json` ve `web` içinde `pnpm api` ister, eksikse derleme söyler. `main` dalındaki göçler asla değiştirilmez.

## Lisans

[MIT Lisansı](LICENSE) ile yayımlanır.
