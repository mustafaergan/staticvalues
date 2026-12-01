# MyDebug Static Values

IntelliJ IDEA eklentisi: IDE'den çalıştırdığınız Java uygulamasında o an ayakta olan statik string'leri anahtara ya da
değere göre bulur ve uygulama çalışırken değiştirir.

[English](README.md)

VS Code için de var: aynı ajan ve bir *Static Values* paneli, [`vscode/`](vscode/README.md) klasöründe.

## Ne yapar

- Yüklenmiş ve başlatılmış sınıfların `static String` alanlarını (private ve `static final` dahil) çalışan JVM'den okur.
- Statik `Map` / `Properties` alanlarının String girdilerini `Sınıf.ALAN[anahtar]` olarak listeler.
- Arama anahtarda (sınıf, alan, map anahtarı), değerde ya da ikisinde yapılır. Kapsam: proje sınıfları, proje ve
  kütüphaneler ya da JDK dahil her şey.
- Satıra çift tıklayınca değer değiştirilir. Değişen satırlar kalın görünür, sağ tık menüsünden eski değere döndürülür.
- Run ve Debug ile çalışır. Hedef JVM: Java 8 - 25.
- **Attach...** ajanı zaten çalışan bir Java uygulamasına yükler (yeniden başlatma gerekmez); **Detach** bağlantıyı
  keser, uygulama çalışmaya devam eder.

## Değer nasıl değiştirilir

| Seçenek | Ne olur | Ne için |
|---|---|---|
| Assign a new string to the field | Statik alan yeni bir String'i gösterir | Final olmayan alanlar, çalışma anında hesaplanan final'lar |
| Put a new string into the map | `map.put(anahtar, değer)` | Map girdileri (değiştirilemez map'te hata verir) |
| Rewrite the existing string in place | String nesnesinin karakterleri değiştirilir | javac'ın kullanıldığı yere gömdüğü derleme zamanı sabitleri |

Bilinmesi gereken sınırlar:

- Yerinde yeniden yazma, yalnızca seçtiğiniz alanı değil, o literal'in JVM'deki bütün kullanımlarını değiştirir.
- javac'ın daha uzun bir sabitle birleştirdiği metin (`"önek" + SABIT`) artık tek başına yoktur, değiştirilemez.
- JIT'in `static final` değere göre derlediği kod eski değeri kullanmaya devam edebilir.
- Yüklenmiş ama henüz başlatılmamış sınıflar listelenmez.

## Nasıl çalışır

`AgentPatcher`, Run ya da Debug ile başlatılan uygulamalara `-javaagent:<eklenti>/agent/staticvalues-agent.jar` ekler.
Ajan (Java 8 bayt kodu, bağımlılıksız) IDE'ye tek bir loopback bağlantısı açıp bekler. Aramada
`Instrumentation.getAllLoadedClasses()` üzerinden gezer ve statik alanları Unsafe ile okur; bu, sınıf başlatıcılarını
tetiklemez ve `--add-opens` gerektirmez. Bilgisayardan dışarı hiçbir şey çıkmaz.

## Derleme

```
.\gradlew.bat buildPlugin      # build/distributions/staticvalues-<sürüm>.zip
.\gradlew.bat agentDist        # build/agent/staticvalues-agent.jar
.\gradlew.bat verifyPlugin
cd vscode; npm install; npx vsce package --no-dependencies   # önce gradlew :agent:jar
```

`JAVA_HOME` JDK 25 olmalı. `sample/src/Demo.java` birkaç statik string'i döngüde yazdırır; eklentiyi denemek için.

## Lisans

Apache-2.0
