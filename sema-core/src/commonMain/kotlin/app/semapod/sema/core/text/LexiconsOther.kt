/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

internal val FINNISH = Lexicon(
    function = "ja on ei se että hän minä sinä me he ne oli olla mutta kun niin kuin jos tai myös ovat mitä " +
        "joka tämä nyt vain",
    filler = "aika aina ainakin ajatella asia asiat asioita edes ehkä eikä eli elikkä en ennen et ette haluan " +
        "hei hyvin hyvä ihan ihmiset ihmisiä ihminen itse jo joku jolla jonka jossa jota jotka jotain " +
        "jotenkin juu juuri jälkeen kai kaikki kaikkea kanssa kautta kertaa kiitos koko koska kuitenkin " +
        "kuka kyllä käy lisäksi luulen meidän meillä melkein mennä mielestä mikä miksi millainen minun " +
        "minulla miten monta muita muuta mulla mun mä myöskin niiden niinku niitä no noin nuo näin nämä " +
        "ok oikein oikeastaan olen olemme olet olette olisi olivat ollut onko paljon pitää pitäisi puhua " +
        "sanoa sanoi sekä sellainen sellaista semmoinen sen sitten sitä siinä siis siitä sille silloin " +
        "siellä sinne sun sä tarkoittaa tehdä tietää tietysti todella tota toinen tosi tulee tuo tuolla " +
        "täällä tähän tällä tällainen tämän tässä tätä vaan vaikka vai varmaan vielä voi voida voidaan " +
        "vuoden vuotta ya yksi yli",
    ad = "Mainos",
    ads = AdPhrases(
        sponsor = """(?:jakson|podcastin|ohjelman) (?:tarjoaa|sponsoroi|mahdollistaa)|kaupallisessa yhteistyössä|""" +
            """kaupallinen yhteistyö|päivän sponsori|sponsorimme|yhteistyökumppanimme""",
        code = """koodilla|alennuskood(?:i|illa|in|ia)|käytä koodia|syötä koodi""",
        offer = """\d+ ?(?:%|prosentin|prosenttia|euron) alennu(?:s|ksen|ksella)|kokeile (?:ilmaiseksi|maksutta)|""" +
            """ensimmäinen kuukausi (?:ilmaiseksi|maksutta)|ilmainen kokeilu(?:jakso)?|ilmainen toimitus""",
        disclaimer = """ehdot (?:voimassa|pätevät)|pelaa vastuullisesti""",
        url = """[\w-]{2,}\.fi|piste (?:fi|com)""",
        contact = """kirjoita meille|laita meille viestiä""",
        chapter = """mainos|mainokset|mainoskatko|kaupallinen yhteistyö""",
    ),
    people = PeoplePhrases(
        guest = """vieras:|vieraat:|vieraanani(?: on)?|vieraanamme(?: on)?|vieraana on|vieraana:?""",
        host = """juonta(?:ja|jat|jana):?|toimittaja(?:t|na)?:""",
        self = "minä olen|mä oon|mä olen|nimeni on|minun nimeni on",
        opening = "olen|täällä|tässä",
        welcome = "tervetuloa",
        speaker = """Puhuja""",
    ),
    refusal = "valitettavasti|anteeksi|olen pahoillani|en voi",
    follow = """tilaa podcast|seuraa meitä|tue podcastia""",
)

internal val HUNGARIAN = Lexicon(
    function = "a az és egy hogy nem is de meg van volt én te ő mi ti ők ezt azt ez ha csak már még mert vagy " +
        "nagyon",
    filler = "abban abból addig akkor aki akik akit alatt általában amely amelyek ami amikor amit annak annyi " +
        "arra át attól azért azok azon azonban aztán be belül benne bár biztos bizony cikk dolog dolgok " +
        "egész egyébként egyik el előtt első emberek ember ennek erre ezek ezért ezen fel felé gondolom " +
        "hanem hát helyett hiszen hogyan hol ide igazából igen ilyen ilyenkor illetve ink ismét itt jó " +
        "jól ja kell kellett ki kicsit köszönöm között le legalább legyen lehet lenne lesz lett ma maga " +
        "magyar majd manapság más mennyi miatt miért míg mikor milyen minden mindenki mindig mint mintha " +
        "mit mivel most mondom mondta nálunk ne nekem neki nekünk nélkül néha néhány nincs olyan oda ok " +
        "ott össze persze pedig pont rá rögtön s saját sem semmi sok sokkal számára szerintem szóval " +
        "szépen szerint szinte talán tehát teljesen tényleg tudod tudom tudja után utána úgy új valaki " +
        "valami való valamint vagyok vagyunk vannak velem vele végül viszont vissza volna voltak",
    ad = "Reklám",
    ads = AdPhrases(
        sponsor = """(?:adás|epizód|podcast|műsor)(?:unk|unkat)? (?:támogatója|szponzora)|(?:mai )?(?:támogatónk|""" +
            """szponzorunk)|fizetett (?:hirdetés|együttműködés)|együttműködő partnerünk|támogatott tartalom""",
        code = """(?:kupon|kedvezmény|promóciós )kód(?:dal|ot|unkkal|ja)?|kóddal""",
        offer = """\d+ ?(?:%|százalék)(?:os)? kedvezmény(?:t|nyel)?|próbáld ki ingyen|ingyenes próba(?:időszak)?|""" +
            """első hónap ingyen(?:es)?|ingyenes szállítás""",
        disclaimer = """kockázatokról és a mellékhatásokról|részvételi feltételek|a játék szabályzata""",
        url = """[\w-]{2,}\.hu|pont (?:hu|com)""",
        contact = """írj nekünk|írjatok nekünk""",
        chapter = """reklám(?:ok)?|hirdetés(?:ek)?|szponzor(?:ok)?|támogatók?""",
    ),
    people = PeoplePhrases(
        guest = """vendég(?:ek|ünk|em)?:|vendégünk|vendégem|a mai vendég|mai vendégünk""",
        host = """műsorvezetők?:?|házigazda:?|szerkesztő-műsorvezető:?""",
        self = "a nevem|én vagyok",
        opening = "itt",
        welcome = "üdvözlök üdvözlöm üdvözöljük köszöntök köszöntöm",
        speaker = """Beszélő|Résztvevő""",
    ),
    refusal = "sajnálom|sajnos|elnézést|nem tudok",
    follow = """iratkozz fel|iratkozzatok fel|kövess minket|kövessetek minket""",
)

internal val TURKISH = Lexicon(
    function = "ve bir bu da de ben sen o biz siz onlar için ile ama çok daha ne gibi değil var mı mi olarak " +
        "ki şey yani kadar sonra",
    filler = "acaba aslında ancak artık aynı az bana bazı belki bence beni benim bile birçok biraz biri bizi " +
        "bize bizim bunlar bunu bunun burada böyle bütün cevap dedi dedim diye diyor diyorum doğru dolayı " +
        "eden eder efendim eğer en evet falan fakat gel geldi gerçekten gereken göre hani hatta hem hemen " +
        "henüz hep hepsi her hiç hiçbir hocam iki ilk ise işte iyi kendi kim kimse lazım merhaba nasıl " +
        "neden nedir nerede neyse niye olan oldu olduğu olduğunu olsa olur oluyor ona onu onun orada oysa " +
        "öyle önce peki sadece sana sanki seni senin sizi size sizin son şimdi şöyle şu tabii tam tamam " +
        "tane teşekkür tüm ya yapmak yapıyor yine yok zaman zaten çünkü üzere şekilde bunlara",
    ad = "Reklam",
    ads = AdPhrases(
        sponsor = """(?:bölüm(?:ün|ümüzün)?|podcast(?:in|imizin)?|program(?:ın|ımızın)?) (?:sponsoru|destekçisi)|""" +
            """sponsorumuz|sponsorluğunda|reklam içerir|ücretli iş birliği""",
        code = """indirim kodu(?:nu|yla|muz|muzu|muzla)?|promosyon kodu|kupon kodu|kodunu kullan\p{L}*|koduyla""",
        offer = """yüzde \p{L}+ indirim|% ?\d+ indirim|\d+ ?% indirim|ücretsiz dene\p{L}*|ilk ay ücretsiz|""" +
            """ücretsiz kargo""",
        disclaimer = """koşullar geçerlidir|yatırım tavsiyesi değildir""",
        url = """[\w-]{2,}\.(?:com\.)?tr|nokta (?:com|tr)""",
        contact = """bize yazın""",
        chapter = """reklam(?:lar)?|sponsor(?:lar|umuz)?""",
    ),
    people = PeoplePhrases(
        guest = """konuk(?:lar|lar[ıi])?:|konuğu?:|(?:bugünkü )?konuğu(?:m|muz)""",
        host = """sunan(?:lar)?:|sunucu(?:lar)?:|hazırlayan ve sunan:?|moderatör:""",
        self = "benim adım|adım|ismim|benim ismim",
        opening = "ben",
        welcome = "hoşgeldiniz hoşgeldin geldiniz",
        speaker = """Konuşmacı|Katılımcı""",
    ),
    refusal = "üzgünüm|maalesef|özür dilerim",
    follow = """abone ol\p{L}*|takip ed\p{L}*|destek ol\p{L}*""",
)

internal val GREEK = Lexicon(
    function = "και το η ο να είναι δεν που με για από τα των στο στη την τον μου σου μας αυτό αλλά θα πολύ " +
        "ένα μια",
    filler = "αν ακόμα ακόμη άλλα άλλο άλλη άλλοι αυτά αυτή αυτές αυτοί αυτός αυτόν αφού βέβαια γιατί δηλαδή " +
        "δύο εγώ εδώ εκεί εκείνο εμείς ένας έναν έτσι έχει έχω έχουμε έχουν ή ήδη ήταν ίδιο ίσως κάθε " +
        "καθόλου κάνει κάνω κάποιος κάποια κάποιο κάτι καλά κατά λέει λέω λίγο λοιπόν μα μάλλον μέσα μετά " +
        "μέχρι μη μην μόνο μπορεί μπορούμε ναι νομίζω ξέρεις ξέρω οι όλα όλο όλοι όλη όμως όπως όπου όταν " +
        "ότι ούτε όχι πάλι πάντα πάρα περίπου πια πιο ποιος πολλά πολλές πολλοί ποτέ πού πράγμα πράγματα " +
        "πρέπει πριν προς πρώτα πώς σαν σας σε σήμερα σιγά στα στις στον στους συγκεκριμένα σωστά τέλος " +
        "τέτοιο τη της τι τις τίποτα του τους τότε τώρα υπάρχει υπάρχουν φορά χρόνια χωρίς ως ώρα",
    ad = "Διαφήμιση",
    ads = AdPhrases(
        sponsor = """(?:επεισόδιο|podcast|εκπομπή) (?:είναι )?(?:χορηγείται|προσφέρεται) από|(?:μεγάλος """ +
            """)?χορηγός (?:του|της|μας)|χορηγούμενο""",
        code = """με (?:τον )?κωδικό|κωδικ(?:ός|ό) (?:έκπτωσης|προσφοράς)|εκπτωτικ(?:ό|ός) κωδικ(?:ό|ός)""",
        offer = """\d+ ?(?:%|τοις εκατό) έκπτωση|έκπτωση \d+|δωρεάν δοκιμή|δοκιμάστε δωρεάν|πρώτος μήνας δωρεάν|""" +
            """δωρεάν μεταφορικά""",
        disclaimer = """ισχύουν όροι|όροι και προϋποθέσεις""",
        url = """[\w-]{2,}\.(?:gr|cy)|τελεία (?:gr|com)""",
        contact = """γράψτε μας|στείλτε μας""",
        chapter = """διαφημίσεις|διαφήμιση|χορηγ(?:οί|ός)""",
    ),
    people = PeoplePhrases(
        guest = """καλεσμέν(?:ος|η|οι|ες):?|καλεσμέν(?:ος|η) μας(?: είναι)?:?(?: ο| η)?""",
        host = """παρουσιάζ(?:ει|ουν):?(?: ο| η)?|παρουσίαση:|παρουσ(?:ιαστής|ιάστρια):|οικοδεσπότης:""",
        self = "είμαι ο|είμαι η|με λένε|ονομάζομαι",
        opening = "εδώ|εδώ ο|εδώ η",
        welcome = "καλωσορίσατε καλώς καλωσήρθατε",
        speaker = """Ομιλητής|Ομιλήτρια""",
    ),
    refusal = "λυπάμαι|δυστυχώς|δεν μπορώ|συγγνώμη",
    follow = """εγγραφείτε|ακολουθήστε μας|στηρίξτε""",
)

internal val INDONESIAN = Lexicon(
    function = "yang dan di ini itu dengan untuk tidak dari dalam akan pada juga saya kami kita mereka ada " +
        "bisa karena atau sudah kalau jadi nggak",
    filler = "adalah agar aja aku anda antara apa apakah bagaimana bahkan bahwa banyak baru begini begitu " +
        "belum benar berapa beberapa betul bila biar bukan buat cara cuma dapat dia dong dua gitu gue hal " +
        "hanya harus hari ia ingin jangan jika kak kalian kamu kan kapan kata kayak ke kepada ketika kok " +
        "lagi lah lain lalu lebih loh lu maka makanya masih mau melakukan memang menjadi menurut mungkin " +
        "mulai nah namun nanti nih nya oke oleh orang paling para pas pasti per pernah pertama pokoknya " +
        "punya saat saja sama sampai sangat satu sebagai sebelum sebenarnya sebuah secara sedang segala " +
        "sehingga sekali sekarang selalu semua sendiri seorang seperti serta sesuatu setelah setiap siapa " +
        "sih sini situ suatu supaya tadi tahu tahun tapi telah tentang tentu terima kasih tersebut terus " +
        "tetap tetapi tuh udah waktu ya yaitu yuk",
    ad = "Iklan",
    ads = AdPhrases(
        sponsor = """(?:episode|podcast|siniar)(?: ini| kali ini)? (?:disponsori|dipersembahkan|didukung) oleh|""" +
            """(?:disponsori|dipersembahkan) oleh|sponsor (?:kita|kami|hari ini|episode ini)""",
        code = """(?:pakai|gunakan|masukkan|dengan) kode|kode (?:promo|diskon|voucher|kupon)""",
        offer = """diskon (?:hingga |sampai )?\d+|\d+ ?(?:%|persen) diskon|coba gratis|gratis ongkir|uji coba """ +
            """gratis""",
        disclaimer = """syarat dan ketentuan|s&k berlaku""",
        url = """[\w-]{2,}\.(?:co\.)?id|titik (?:com|id)""",
        contact = """kirim email|hubungi kami""",
        chapter = """iklan|sponsor""",
    ),
    people = PeoplePhrases(
        guest = """bintang tamu:?|tamu:|tamu (?:kita|kami)(?: hari ini)?(?: adalah)?|wawancara dengan|berbincang """ +
            """dengan|ngobrol bareng|ngobrol dengan""",
        host = """pembawa acara:|pemandu:|dipandu oleh|dibawakan oleh""",
        self = "nama saya|nama saya adalah|perkenalkan saya|nama gue|nama aku",
        opening = "saya|bersama saya|dengan saya|gue",
        welcome = "selamat",
        speaker = """Pembicara|Penutur""",
    ),
    refusal = "maaf|sayangnya|saya tidak bisa",
    follow = """berlangganan|ikuti kami|dukung kami""",
)

internal val VIETNAMESE = Lexicon(
    function = "và là của không có một những được trong cho với này người tôi chúng ta thì mà cũng như khi đã " +
        "sẽ các đó rất nhiều",
    filler = "ai ấy anh bạn bao bằng bây bị biết bởi cả cái càng cần chỉ chị chưa chứ con còn cùng cứ đang đâu " +
        "đây để đến đều đi điều do đúng em gì giờ hai hay hết hiện hơn hoặc họ khác lại làm lên lúc luôn " +
        "mình mọi mới muốn nào nay năm nên nếu ngày nghĩa nghĩ ngay nhé nhỉ nhưng nhất nhau nó nói nữa ở " +
        "ông phải qua ra rằng rồi sau sao sự tại tất tới theo thế thật thấy thứ tức từ từng vào vẫn vậy " +
        "về vì việc vừa xong xin ừ",
    ad = "Quảng cáo",
    ads = AdPhrases(
        sponsor = """(?:tập|podcast|chương trình)(?: này| hôm nay)? (?:được )?tài trợ bởi|được tài trợ bởi|nhà """ +
            """tài trợ|đơn vị tài trợ""",
        code = """(?:nhập|dùng|sử dụng) mã|mã (?:giảm giá|khuyến mãi|ưu đãi)""",
        offer = """giảm (?:giá |ngay |đến )?\d+ ?(?:%|phần trăm)|dùng thử miễn phí|miễn phí tháng đầu|miễn phí """ +
            """vận chuyển""",
        disclaimer = """điều khoản và điều kiện""",
        url = """[\w-]{2,}\.vn|chấm (?:com|vn)""",
        contact = """viết thư cho""",
        chapter = """quảng cáo|nhà tài trợ""",
    ),
    people = PeoplePhrases(
        guest = """khách mời:?|khách mời (?:hôm nay|của chúng ta)(?: là)?|trò chuyện (?:với|cùng)|phỏng vấn""",
        host = """người dẫn(?: chương trình)?:|dẫn chương trình:""",
        self = "tôi là|mình là|tên tôi là|mình tên là|tôi tên là",
        opening = "đây là",
        welcome = "chào mừng",
        speaker = """Người nói|Diễn giả""",
    ),
    refusal = "xin lỗi|rất tiếc|tôi không thể",
    follow = """đăng ký kênh|theo dõi chúng tôi|ủng hộ""",
)
