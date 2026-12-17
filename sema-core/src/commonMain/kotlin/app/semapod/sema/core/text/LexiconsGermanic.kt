/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

internal val DUTCH = Lexicon(
    function = "de het een en is zijn niet ik je jij wij we ze van te in op voor met dat dit maar als wat ook " +
        "nog wel er",
    filler = "aan al alle alles alleen andere bij ben bent dan daar dus deze die door eens echt eigenlijk " +
        "elkaar gaan gaat geen gewoon goed had heb hebben heeft heel hem hen hier hij hoe hun iets iemand " +
        "inderdaad jaar jullie kan komen komt kunnen laten maken me meer mensen mijn misschien moet " +
        "moeten na naar natuurlijk niets nou nu of om omdat ons onze over precies soort steeds toch toen " +
        "tot uit uur veel via vind waar waarom want waren was weet weer werd wil worden wordt zeg zeggen " +
        "zei zich zien zo zoals zou zullen",
    ad = "Reclame",
    ads = AdPhrases(
        sponsor = """(?:aflevering|podcast) wordt (?:mede )?(?:mogelijk gemaakt|gesponsord|aangeboden) door|""" +
            """(?:mogelijk gemaakt|gesponsord) door|onze sponsors?|de sponsor van|betaalde samenwerking""",
        code = """met (?:de )?(?:kortings)?code|gebruik (?:de )?(?:kortings)?code|kortingscode|actiecode""",
        offer = """\d+ ?(?:%|procent|euro) korting|gratis (?:proberen|uitproberen|proefperiode)|probeer (?:het """ +
            """)?gratis|eerste maand gratis|gratis verzending""",
        disclaimer = """voorwaarden van toepassing|speel bewust|kijk voor de voorwaarden""",
        url = """[\w-]{2,}\.(?:nl|be)|punt (?:nl|com|be)""",
        contact = """schrijf ons|stuur ons een""",
        chapter = """reclame|advertenties?|sponsors?""",
    ),
    people = PeoplePhrases(
        guest = """gasten?:|te gast(?: is| zijn)?|onze gast(?: is)?|in gesprek met|interview met|we praten met|""" +
            """ik praat met""",
        host = """gepresenteerd door|presentatie:|presentator(?:en)?:|presentatrice:""",
        self = "ik ben|mijn naam is|ik heet",
        opening = "dit is|hier is",
        welcome = "welkom",
        speaker = """Spreker""",
    ),
    refusal = "sorry|het spijt me|helaas|ik kan",
    follow = """abonneer je|volg ons|steun ons|steun de podcast""",
)

internal val SWEDISH = Lexicon(
    function = "och är inte jag du vi de det en ett av till på för med att som men om vad också har var",
    filler = "alla allt alltså andra bara blev bli blir bra den denna deras dess dessa detta dig din där då " +
        "efter egentligen eller faktiskt fan få får från ganska genom ger gick gjorde går gör göra hade " +
        "han hans hej hela helt henne her hon honom hur här ihop ingen inget ja jo just kan kanske kom " +
        "kommer kunde lite man mer mig min mitt mycket många måste ni nej nog nu någon något några när " +
        "okej oss precis samma sedan sen ser sig sin sitt ska skulle så säga säger sådan tack tror typ " +
        "under upp ut vara varför varje vet vid vilken vill väl vår år än även över",
    ad = "Reklam",
    ads = AdPhrases(
        sponsor = """(?:avsnittet|podden|podcasten|programmet) (?:är )?(?:sponsras|sponsrat|presenteras) av|""" +
            """(?:sponsras|sponsrat) av|dagens sponsor|våra? sponsor(?:er)?|i betalt samarbete med|betalt """ +
            """samarbete""",
        code = """med (?:rabatt)?koden|använd (?:rabatt)?koden|ange koden|rabattkod(?:en)?""",
        offer = """\d+ ?(?:%|procent|kronor) rabatt|prova gratis|testa gratis|gratis i \d+|första månaden gratis|""" +
            """fri frakt""",
        disclaimer = """villkor gäller|spela ansvarsfullt|stödlinjen""",
        url = """[\w-]{2,}\.se|punkt (?:se|com)""",
        contact = """mejla oss|skriv till oss""",
        chapter = """annons(?:er)?|reklam|sponsor(?:er)?|betalt samarbete""",
    ),
    people = PeoplePhrases(
        guest = """gäst(?:er)?:|(?:dagens|veckans|min|vår) gäst(?: är)?|intervju med|i samtal med|gästas av""",
        host = """programledare:?|programledare är|värd(?:ar)?:""",
        self = "jag heter|jag är|mitt namn är",
        opening = "det här är|här är",
        welcome = "välkommen välkomna",
        speaker = """Talare""",
    ),
    refusal = "tyvärr|jag kan inte|förlåt|ursäkta",
    follow = """prenumerera|följ oss|stöd podden""",
)

internal val DANISH = Lexicon(
    function = "og er ikke jeg du vi de det en et af til på for med at som men om hvad også har var noget " +
        "nogle meget mig dig sig blive blev nu efter selv",
    filler = "alle alt altså anden andre bare begge bliver da den denne der deres dem dette din disse egentlig " +
        "eller fordi fra faktisk få får gerne gik godt gør gøre går ham han hans have havde hele her " +
        "hende hendes hun hvem hver hvis hvor hvordan hvorfor hvornår ind ingen intet ja jo kan kom " +
        "kommer kun kunne lidt lige mand mange mere min mit mod måske nej nogen når ned nok os over sagde " +
        "samme ses siger sige sin sit skal skulle sådan så tak tror ud under ved vel vil ville vores være " +
        "været år",
    ad = "Reklame",
    ads = AdPhrases(
        sponsor = """(?:afsnittet|podcasten|programmet|episoden) (?:er |bliver )?(?:sponsoreret|præsenteret|""" +
            """støttet) af|sponsoreret af|dagens sponsor|vores sponsor(?:er)?|i betalt samarbejde med|""" +
            """betalt samarbejde""",
        code = """med (?:rabat)?koden|brug (?:rabat)?koden|indtast koden|rabatkoden?""",
        offer = """\d+ ?(?:%|procent|kroner) rabat|prøv (?:det )?gratis|gratis i \d+|første måned gratis|gratis """ +
            """prøveperiode|fri fragt""",
        disclaimer = """vilkår gælder|spil ansvarligt""",
        url = """[\w-]{2,}\.dk|punktum (?:dk|com)""",
        contact = """skriv til os""",
        chapter = """reklamer?|annoncer?|sponsor(?:er)?""",
    ),
    people = PeoplePhrases(
        guest = """gæst(?:er)?:|(?:dagens|ugens|min|vores) gæst(?: er)?|interview med|i samtale med|besøg af""",
        host = """værter:|vært:?|vært er|tilrettelagt af|tilrettelæggelse:""",
        self = "jeg hedder|jeg er|mit navn er",
        opening = "det her er|her er",
        welcome = "velkommen",
        speaker = """Taler""",
    ),
    refusal = "desværre|jeg kan ikke|beklager|undskyld",
    follow = """abonner|abonnér|følg os|støt podcasten""",
)

internal val NORWEGIAN = Lexicon(
    function = "og er ikke jeg du vi de det en et av til på for med at som men om hva også har var noe noen " +
        "mye meg deg seg bli ble nå etter selv",
    filler = "alle alt altså andre bare blir da den denne der deres dem dette din disse eller egentlig faktisk " +
        "fordi fra får få gjerne gikk godt gjør gjøre går ham han hans hadde hele helt henne hennes her " +
        "hun hvem hver hvis hvor hvordan hvorfor når inn ingen ingenting ja jo kan kanskje kom kommer " +
        "kunne litt liksom man mange mener mer min mitt mot må nei ned nok opp oss over sa samme sier si " +
        "sin sitt skal skulle slik sånn så takk tror under ut ved vel vet vil ville vår være vært år",
    ad = "Reklame",
    ads = AdPhrases(
        sponsor = """(?:episoden|podkasten|podcasten|programmet) (?:er |blir )?(?:sponset|sponses|presentert|""" +
            """støttet) av|(?:sponset|sponses) av|dagens sponsor|vår sponsor|våre sponsorer|i betalt """ +
            """samarbeid med|betalt samarbeid""",
        code = """med (?:rabatt)?koden|bruk (?:rabatt)?koden|skriv inn koden|rabattkoden?""",
        offer = """\d+ ?(?:%|prosent|kroner) rabatt|prøv (?:det )?gratis|gratis i \d+|første måned(?:en)? gratis|""" +
            """gratis prøveperiode|fri frakt""",
        disclaimer = """vilkår gjelder|spill ansvarlig""",
        url = """[\w-]{2,}\.no|punktum (?:no|com)""",
        contact = """skriv til oss""",
        chapter = """reklame|annonser?|sponsor(?:er)?""",
    ),
    people = PeoplePhrases(
        guest = """gjest(?:er)?:|(?:dagens|ukens|min|vår) gjest(?: er)?|intervju med|i samtale med|besøk av""",
        host = """programleder(?:e)?:?|programleder er|vert(?:er)?:""",
        self = "jeg heter|jeg er|mitt navn er",
        opening = "dette er|her er",
        welcome = "velkommen",
        speaker = """Taler""",
    ),
    refusal = "dessverre|jeg kan ikke|beklager",
    follow = """abonner|følg oss|støtt podkasten""",
)
