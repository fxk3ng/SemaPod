/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

/** A talk, an ad read, and show notes introducing a guest, all made up for these tests. */
internal class Sample(val talk: String, val ad: String, val notes: String, val guest: String)

internal object LanguageSamples {
    val ALL: Map<String, Sample> = mapOf(
        "nl" to Sample(
            "Ik denk dat we het daar al over gehad hebben, maar het is ook niet zo dat de partijen " +
                "er nog wel uit komen. Dat is wat ik ervan vind.",
            "Deze aflevering wordt mogelijk gemaakt door Zonnekaas. Met de code PODCAST krijg je 20 " +
                "procent korting.",
            "Te gast is Mara Veldhuis, sterrenkundige.",
            "Mara Veldhuis",
        ),
        "sv" to Sample(
            "Jag tror att det är en fråga som vi inte har pratat om, men det var också så att de " +
                "inte hade tid för det.",
            "Det här avsnittet sponsras av Solost. Använd koden PODD så får du 20 procent rabatt.",
            "Dagens gäst är Mara Lindqvist, astronom.",
            "Mara Lindqvist",
        ),
        "da" to Sample(
            "Jeg tror, at det er noget, som vi ikke har talt om, men det var også sådan, at de ikke " +
                "havde tid til det, og hvad så?",
            "Dette afsnit er sponsoreret af Solost. Brug koden POD og få 20 procent rabat.",
            "Dagens gæst er Mara Kjeldsen, astronom.",
            "Mara Kjeldsen",
        ),
        "nb" to Sample(
            "Jeg tror at det er noe som vi ikke har snakket om, men det var også slik at de ikke " +
                "hadde tid til det, og hva så?",
            "Denne episoden er sponset av Solost. Bruk koden POD og få 20 prosent rabatt.",
            "Dagens gjest er Mara Solheim, astronom.",
            "Mara Solheim",
        ),
        "fr" to Sample(
            "Je pense que nous en avons déjà parlé, mais ce n'est pas la question. Les gens sont " +
                "très contents et elle est avec nous pour la suite.",
            "Cet épisode est sponsorisé par Solfromage. Avec le code POD, vous avez 20 % de " +
                "réduction.",
            "Notre invitée est Mara Delorme, astronome.",
            "Mara Delorme",
        ),
        "es" to Sample(
            "Yo creo que ya hemos hablado de eso, pero no es la cuestión. Los vecinos están muy " +
                "contentos y ella también está con nosotros por la tarde.",
            "Este episodio está patrocinado por Quesosol. Con el código POD tienes un 20 % de " +
                "descuento.",
            "Nuestra invitada es Mara Quintero, astrónoma.",
            "Mara Quintero",
        ),
        "it" to Sample(
            "Io credo che ne abbiamo già parlato, ma non è questo il punto. Gli abitanti sono molto " +
                "contenti e anche lei è con noi per la serata.",
            "Questo episodio è offerto da Solformaggio. Con il codice POD hai il 20 % di sconto.",
            "La nostra ospite è Mara Benvolio, astronoma.",
            "Mara Benvolio",
        ),
        "pt" to Sample(
            "Eu acho que já falámos disso, mas não é essa a questão. Os vizinhos estão muito " +
                "contentes e ela também está com a gente para a tarde.",
            "Este episódio é patrocinado por Queijosol. Use o código POD e tenha 20 % de desconto.",
            "Nossa convidada é Mara Figueira, astrónoma.",
            "Mara Figueira",
        ),
        "ro" to Sample(
            "Eu cred că am vorbit deja despre asta, dar nu este problema. Vecinii sunt foarte " +
                "mulțumiți și ea este cu noi pentru seară, ca să fie bine.",
            "Acest episod este sponsorizat de Solbrânză. Folosește codul POD și ai 20 % reducere.",
            "Invitata noastră este Mara Codreanu, astronom.",
            "Mara Codreanu",
        ),
        "ca" to Sample(
            "Jo crec que ja n'hem parlat, però no és aquest el tema. Els veïns són molt contents i " +
                "ella també està amb nosaltres per la tarda.",
            "Aquest episodi està patrocinat per Formatgesol. Amb el codi POD tens un 20 % de " +
                "descompte.",
            "La nostra convidada és Mara Puigdomènec, astrònoma.",
            "Mara Puigdomènec",
        ),
        "pl" to Sample(
            "Ja myślę, że już o tym mówiliśmy, ale to nie jest problem. Sąsiedzi się cieszą i ona " +
                "też jest z nami, jak co tydzień, do wieczora.",
            "Partnerem odcinka jest Serosłońce. Z kodem POD dostaniesz 20 % zniżki.",
            "Gościem jest Mara Zielonka, astronomka.",
            "Mara Zielonka",
        ),
        "cs" to Sample(
            "Já si myslím, že už jsme o tom mluvili, ale to není problém. Sousedé jsou rádi a ona je " +
                "tak s námi, jak to má být, pro celý večer.",
            "Partnerem epizody je Sýroslunce. S kódem POD máte 20 % sleva.",
            "Hostem je Mara Zelenková, astronomka.",
            "Mara Zelenková",
        ),
        "ru" to Sample(
            "Я думаю, что мы уже об этом говорили, но это не проблема. Соседи рады, и она тоже с " +
                "нами, как всегда, а вы ещё не были у них.",
            "Спонсор этого выпуска — Сыросолнце. По промокоду ПОД скидка 20 процентов.",
            "Гость выпуска: Мара Зеленцова, астроном.",
            "Мара Зеленцова",
        ),
        "uk" to Sample(
            "Я думаю, що ми вже про це говорили, але це не проблема. Сусіди раді, і вона теж із " +
                "нами, як завжди, а ви ще не були у них.",
            "Спонсор цього випуску — Сиросонце. За промокодом ПОД знижка 20 відсотків.",
            "Гостя випуску: Мара Зеленчук, астрономка.",
            "Мара Зеленчук",
        ),
        "fi" to Sample(
            "Minä luulen, että me olemme jo puhuneet siitä, mutta se ei ole ongelma. Naapurit ovat " +
                "iloisia ja hän on myös täällä, kun ilta tulee niin kuin aina.",
            "Tämän jakson tarjoaa Aurinkojuusto. Koodilla POD saat 20 prosentin alennuksen.",
            "Vieraana on Mara Koivuranta, tähtitieteilijä.",
            "Mara Koivuranta",
        ),
        "hu" to Sample(
            "Én azt hiszem, hogy erről már beszéltünk, de ez nem baj. A szomszédok örülnek, és ő is " +
                "itt van velünk, mert még nagyon korán van.",
            "A podcast támogatója a Napsajt. A POD kuponkóddal 20 százalék kedvezményt kapsz.",
            "Vendégünk Mara Zöldi, csillagász.",
            "Mara Zöldi",
        ),
        "tr" to Sample(
            "Ben bunu daha önce de konuştuk diye düşünüyorum ama bu sorun değil. Komşular çok mutlu " +
                "ve o da bizimle, yani her şey olarak ne kadar güzel.",
            "Bu bölümün sponsoru Güneşpeynir. İndirim kodu POD ile yüzde yirmi indirim.",
            "Konuk: Mara Yeşiltepe, gökbilimci.",
            "Mara Yeşiltepe",
        ),
        "el" to Sample(
            "Νομίζω ότι το έχουμε ήδη πει, αλλά αυτό δεν είναι πρόβλημα. Οι γείτονες είναι πολύ " +
                "χαρούμενοι και αυτή είναι μαζί μας για το βράδυ.",
            "Χορηγός του επεισοδίου είναι η Ηλιοτύρι. Με κωδικό POD έχετε 20 % έκπτωση.",
            "Καλεσμένη: Μάρα Πρασίνου, αστρονόμος.",
            "Μάρα Πρασίνου",
        ),
        "id" to Sample(
            "Saya pikir kita sudah pernah membahas ini, tapi itu tidak jadi masalah karena mereka " +
                "juga senang dan akan ada di sini dengan kami untuk malam ini.",
            "Episode ini disponsori oleh Kejusurya. Pakai kode POD untuk diskon 20 persen.",
            "Bintang tamu: Mara Wijayanti, astronom.",
            "Mara Wijayanti",
        ),
        "vi" to Sample(
            "Tôi nghĩ là chúng ta đã nói về chuyện này rồi, nhưng không có gì cả. Những người hàng " +
                "xóm rất vui và cũng sẽ ở đó với tôi cho đến tối.",
            "Tập này được tài trợ bởi Phômaimặttrời. Nhập mã POD để được giảm giá 20 %.",
            "Khách mời: Lê Thị Mara, nhà thiên văn.",
            "Lê Thị Mara",
        ),
        "ar" to Sample(
            "أعتقد أننا تحدثنا عن هذا من قبل، ولكن هذا ليس مشكلة. الجيران سعداء وهي معنا اليوم.",
            "هذه الحلقة برعاية جبنة الشمس. استخدموا كود POD واحصلوا على خصم 20 بالمئة.",
            "ضيف الحلقة تحدث طويلا.\nالضيف: مارا الخضراء",
            "مارا الخضراء",
        ),
        "hi" to Sample(
            "मुझे लगता है कि हम इस बारे में पहले बात कर चुके हैं, लेकिन यह कोई समस्या नहीं है। " +
                "पड़ोसी भी खुश हैं।",
            "इस एपिसोड के प्रायोजक हैं सूरज पनीर। कूपन कोड POD से 20 प्रतिशत की छूट मिलेगी।",
            "अतिथि: मारा हरितकर",
            "मारा हरितकर",
        ),
        "ja" to Sample(
            "この話はもう前にしたと思いますけど、それは問題ではないですね。近所の人もとても喜んでいます。",
            "この番組は太陽チーズの提供でお送りします。クーポンコードPODで20%オフです。",
            "ゲスト：緑川まら（天文学者）",
            "緑川まら",
        ),
        "zh" to Sample(
            "我觉得我们已经谈过这个问题了，但是没有关系。邻居们都很高兴，她今天也在。",
            "本期节目由太阳奶酪赞助播出。输入优惠码POD，可以享受八折优惠。",
            "嘉宾：绿玛拉，天文学家",
            "绿玛拉",
        ),
        "ko" to Sample(
            "제 생각에는 이 이야기를 벌써 한 것 같은데 그건 문제가 아니에요. 이웃들도 아주 좋아하고 있어요.",
            "이번 에피소드는 해치즈의 협찬으로 제작되었습니다. 할인코드 POD를 쓰면 20% 할인됩니다.",
            "게스트: 초마라 (천문학자)",
            "초마라",
        ),
        "th" to Sample(
            "ผมคิดว่าเราเคยพูดเรื่องนี้ไปแล้ว แต่มันไม่ใช่ปัญหา เพื่อนบ้านก็ดีใจมากครับ",
            "รายการนี้สนับสนุนโดยชีสตะวัน ใส่โค้ดส่วนลด POD รับส่วนลด 20 เปอร์เซ็นต์",
            "แขกรับเชิญ: มารา เขียวขจี",
            "มารา เขียวขจี",
        ),
    )
}
