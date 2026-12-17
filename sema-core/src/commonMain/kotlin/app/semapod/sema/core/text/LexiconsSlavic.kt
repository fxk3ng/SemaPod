/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

internal val POLISH = Lexicon(
    function = "i jest nie ja ty my oni to w na z że do jak ale się tak co już czy",
    filler = "albo ani aż bardzo bez bo był była było były być będzie będą bym chcę chce chodzi choć chyba " +
        "ciebie coś czasem czego czyli dalej dla dlaczego dlatego dobra dobrze dokładnie dwa dziękuję " +
        "dzisiaj dziś gdy gdzie go ich ile im inne innych iż jakby jakiś jakaś jakieś jako jakoś je " +
        "jednak jego jej jemu jeszcze jeśli jeżeli każdy kiedy kto która które którego której który " +
        "których którzy lat lub ludzi ludzie ma mam mamy mają mi mnie moim może możemy można mój moja mu " +
        "musi nam nami nas nasz nasza natomiast nawet nic nich nim niż no nią o od ogóle okej on ona ono " +
        "oraz pan pani po pod ponieważ potem powiedzieć powiem prostu przed przez przy razy raz rok roku " +
        "rzecz rzeczy są siebie sobie swoje tam taka taki takie także tego tej temu ten też teraz ta te " +
        "tę trochę trzeba tu tutaj tylko tym tych u właśnie we wiem wiesz więc wszystko wszystkie " +
        "wszystkich wtedy za zawsze ze znaczy został żeby",
    ad = "Reklama",
    ads = AdPhrases(
        sponsor = """(?:sponsorem|partnerem) (?:tego |dzisiejszego )?(?:odcinka|podcastu|programu)|odcinek """ +
            """sponsorowany|sponsorowan[ye] przez|materiał sponsorowany|płatna współpraca|nasz(?:ym)? """ +
            """sponsor(?:em)?""",
        code = """z kodem|kod(?:em|u)? (?:rabatow(?:y|ym|ego)|promocyjn(?:y|ym|ego)|zniżkow(?:y|ym|ego))|użyj """ +
            """kodu|wpisz kod""",
        offer = """\d+ ?(?:%|procent) (?:zniżki|rabatu|taniej)|(?:zniżka|rabat) \d+|wypróbuj za darmo|bezpłatny """ +
            """okres próbny|pierwszy miesiąc (?:za darmo|gratis)|darmowa dostawa""",
        disclaimer = """regulamin promocji|szczegóły (?:w regulaminie|na stronie)|przed użyciem zapoznaj się|""" +
            """graj odpowiedzialnie""",
        url = """[\w-]{2,}\.pl|kropka (?:pl|com)""",
        contact = """napiszcie do nas|napisz do nas|piszcie""",
        chapter = """reklam[ay]|sponsor(?:zy)?|partner odcinka|współpraca reklamowa""",
    ),
    people = PeoplePhrases(
        guest = """gość:|goście:|gościem (?:jest|odcinka jest|podcastu jest)|(?:mój|moim|naszym|nasz) goś(?:ć|""" +
            """ciem)(?: jest)?""",
        host = """prowadząc[ya]:?|prowadzenie:|prowadzi:?|prowadzą:?|gospodarz:""",
        self = "jestem|nazywam się|mam na imię",
        opening = "tu|mówi|z tej strony",
        welcome = "witam witajcie witamy",
        speaker = """Mówca|Rozmówca|Uczestnik""",
    ),
    refusal = "przepraszam|niestety|nie mogę",
    follow = """subskrybuj(?:cie)?|zasubskrybuj(?:cie)?|obserwuj(?:cie)? nas|wesprzyj(?:cie)?""",
)

internal val CZECH = Lexicon(
    function = "a je není jsou já ty my oni to v na z že do jak ale se tak co už jsem být který které pro",
    filler = "ani asi bez bude budou budu by byl byla bylo byly bych byste chce chci což další děkuju děkuji " +
        "dneska dnes dobře docela dva dělá dělat ho hodně i jako jaké jaký jeho její jejich jen jenom " +
        "ještě jestli jestliže ji jich jim jinak jiné jo jsi jsme jste kde kdo kdy když každý kolem která " +
        "kteří kterou kvůli lidi lidí lidé má mám máme mají mě mezi mi mně moc možná může můžeme můj musí " +
        "myslím nám nás náš naše nebo něco nějak nějaký nějaké nějaká někdo někdy než ne nic no o od ona " +
        "on ono ony pak po pod podle pořád potom protože prostě proto první před přes přesně při rok roky " +
        "roku řekl říct říká s sám samozřejmě si své svůj spíš stejně tady tahle také taky takže takový " +
        "takové tam tato te tedy ten tento teď těch tím tito toho tom tomu trochu třeba tu tuto u určitě " +
        "vám vás ve vlastně vůbec vy však všechno všechny všichni vždycky za zase ze",
    ad = "Reklama",
    ads = AdPhrases(
        sponsor = """(?:sponzorem|partnerem) (?:této |tohoto |dnešní(?:ho)? )?(?:epizody|podcastu|dílu|pořadu)|""" +
            """(?:epizodu|podcast|díl|pořad) (?:vám )?(?:přináší|sponzoruje)|sponzorováno|placená """ +
            """spolupráce|náš sponzor""",
        code = """s kódem|slevov(?:ý|ým|ého) kód(?:em|u)?|zadejte kód|použijte kód""",
        offer = """slev(?:a|u|ou) \d+|\d+ ?(?:%|procent) sleva|vyzkoušejte zdarma|první měsíc zdarma|doprava """ +
            """zdarma""",
        disclaimer = """platí obchodní podmínky|podmínky akce|čtěte pečlivě""",
        url = """[\w-]{2,}\.(?:cz|sk)|tečka (?:cz|com)""",
        contact = """napište nám|pište nám""",
        chapter = """reklam[ay]|sponzoři|sponzor""",
    ),
    people = PeoplePhrases(
        guest = """host:|hosté:|hostem (?:je|byl|byla|podcastu je)|hosty jsou|mým hostem je|naším hostem je""",
        host = """moderuje:?|moderátor(?:ka|ři)?:|uvádí:?|průvodce:""",
        self = "já jsem|jmenuji se|jmenuju se|moje jméno je",
        opening = "jsem|tady|u mikrofonu",
        welcome = "vítejte vítám vítáme",
        speaker = """Mluvčí|Řečník""",
    ),
    refusal = "omlouvám se|bohužel|nemohu",
    follow = """odebírejte|sledujte nás|podpořte""",
)

internal val RUSSIAN = Lexicon(
    function = "и в не на я что он с как это но а то все она так его к у же вы за бы по только мне было вот от " +
        "меня ещё нет о из ему когда мы есть",
    filler = "без более больше будет будут буду был была были быть вам вас ваш весь во вообще вопрос всегда " +
        "всего всё всех где года год да даже два делать для до должен друг другие другой её если зачем " +
        "здесь знаете знаю значит или именно иногда им их какая какие какой какое какие-то какой-то " +
        "каждый кажется ко которая которые который которых кто конечно короче лет ли либо люди людей " +
        "людям между много можем может можно мой моя момент надо нам нас наш него неё нельзя несколько ни " +
        "никогда ним них ничего ну нужно об один одна оно они опять ой перед под пока потом потому почему " +
        "поэтому правда при про просто раз разве сам самое самый сейчас себе себя сегодня сказал сказать " +
        "скажем со собой спасибо собственно совсем такая также такие такое такой там тебе тебя тем теперь " +
        "тех типа того тоже той том тот тогда три ты тут уж уже хорошо хотя хочу чего человек чем через " +
        "что-то чтобы чуть эта эти этим этих этого этой этом этот эту",
    ad = "Реклама",
    ads = AdPhrases(
        sponsor = """(?:спонсор(?:ы)?|партн[её]р) (?:этого |сегодняшнего |нашего )?(?:выпуска|подкаста|эпизода|""" +
            """программы)|(?:выпуск|эпизод|подкаст) (?:выходит|создан|сделан|записан) при поддержке|на """ +
            """правах рекламы|наш спонсор|рекламодатель""",
        code = """по промокоду|промокод(?:у|ом|а)?|введите код""",
        offer = """скидк(?:а|у|ой|и) (?:в |до )?\d+|\d+ ?(?:%|процент(?:а|ов)?) скидк[аиу]|попробуйте бесплатно|""" +
            """пробный период|первый месяц бесплатно|бесплатная доставка""",
        disclaimer = """подробности (?:на сайте|по ссылке)|имеются противопоказания|необходима консультация """ +
            """специалиста|не является (?:публичной офертой|индивидуальной инвестиционной рекомендацией)""",
        url = """[\p{L}\w-]{2,}\.(?:ru|рф|by|kz)|точка (?:ру|ком|рф)""",
        contact = """пишите нам|напишите нам""",
        chapter = """реклам[аы]|рекламная пауза|спонсоры?""",
    ),
    people = PeoplePhrases(
        guest = """гость:|гости:|гостья:|гость (?:выпуска|подкаста|программы):?|(?:мой|наш) гость|(?:моя|наша) """ +
            """гостья|в гостях(?: у нас)?:?|сегодня в гостях""",
        host = """ведущ(?:ий|ая|ие)(?: подкаста| программы| выпуска)?:?""",
        self = "меня зовут|моё имя|мое имя",
        opening = "я|это|с вами|с вами я|у микрофона",
        welcome = "приветствую приветствуем пожаловать",
        speaker = """Спикер|Говорящий|Участник""",
    ),
    refusal = "извините|к сожалению|я не могу|простите",
    follow = """подписывайтесь|подпишитесь|поддержите|следите за нами""",
)

internal val UKRAINIAN = Lexicon(
    function = "і в не на я що він з як це але а то все вона так його до у ж ви за би по тільки мені було від " +
        "мене ще немає про із коли ми є та й",
    filler = "або абсолютно без більше буде будуть бути був була були вам вас вже весь вони воно всі всього " +
        "власне взагалі де дві два дуже для дякую ей завжди зараз зі її їх їм іноді інші інший кожен " +
        "коли-небудь краще який яка яке які якщо якось кажу каже люди людей мій моя можна може можемо " +
        "можу має маємо мають нам нас наш наша ні ніколи нічого ну навіть наприклад насправді нього неї " +
        "них один одна от отже ось перед після під потім потрібно при просто раз рік років роки сам саме " +
        "свій себе собі сьогодні сказати скажімо тому тоді теж тебе ти тим тих того той тобто такий така " +
        "таке такі там тут трохи хоч хто хтось хочу через чи чого чому чим щоб щось щодо ця ці цей цього " +
        "цьому цю",
    ad = "Реклама",
    ads = AdPhrases(
        sponsor = """(?:спонсор(?:и)?|партнер) (?:цього |сьогоднішнього |нашого )?(?:випуску|подкасту|епізоду|""" +
            """програми)|(?:випуск|епізод|подкаст) (?:виходить|створено|створений|записано) за підтримки|""" +
            """на правах реклами|наш спонсор""",
        code = """за промокодом|промокод(?:ом|у)?|введіть код""",
        offer = """знижк(?:а|у|ою|и) (?:у |в |до )?\d+|\d+ ?(?:%|відсотк(?:ів|и)) знижки|спробуйте безкоштовно|""" +
            """пробний період|перший місяць безкоштовно|безкоштовна доставка""",
        disclaimer = """деталі (?:на сайті|за посиланням)|самолікування може бути шкідливим""",
        url = """[\p{L}\w-]{2,}\.(?:ua|укр)|крапка (?:юей|ком|укр)""",
        contact = """пишіть нам|напишіть нам""",
        chapter = """реклам[аи]|рекламна пауза|спонсори?""",
    ),
    people = PeoplePhrases(
        guest = """гість:|гості:|гостя:|гостя? (?:випуску|подкасту|програми):?|(?:мій|наш) гість|(?:моя|наша) """ +
            """гостя|[ув] гостях(?: у нас)?:?""",
        host = """ведуч(?:ий|а|і)(?: подкасту| програми| випуску)?:?""",
        self = "мене звати|мене звуть|моє ім'я|моє ім’я",
        opening = "я|це|з вами|з вами я|біля мікрофона",
        welcome = "вітаю вітаємо запрошуємо",
        speaker = """Спікер|Учасник|Мовець""",
    ),
    refusal = "вибачте|на жаль|я не можу|перепрошую",
    follow = """підписуйтесь|підписуйтеся|підпишіться|підтримайте|стежте за нами""",
)
