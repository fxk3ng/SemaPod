/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.text

internal val FRENCH = Lexicon(
    function = "le la les et est sont pas je tu nous vous ils elle un une des du de dans pour avec que qui ce " +
        "cette mais si on au aux sur très bien",
    filler = "alors après aussi autre autres avait avant avez avoir avons bah beaucoup ben bon bref car cela " +
        "ces ceux chaque chez chose choses comme comment d'accord déjà depuis deux dire dis dit donc dont " +
        "effectivement elles encore enfin en entre était étaient été être eux eu faire fait faut fois " +
        "font genre gens hein ici il jamais j'ai juste justement là leur leurs lui maintenant même merci " +
        "mes moi moins moment mon mot ne non nos notre notamment oui ou où par parce parler pareil peu " +
        "peut peux plus plusieurs plutôt pourquoi pouvoir premier puis quand quelque quelques quel quelle " +
        "quoi rien sa sans sera serait ses soit son sorte sous suis surtout ta tellement temps tous tout " +
        "toute toutes trop trouve va vais venir vers veut voilà voir vois vont votre vraiment vrai",
    ad = "Publicité",
    ads = AdPhrases(
        sponsor = """(?:épisode|podcast|émission) (?:(?:vous )?est )?(?:sponsorisée?|présentée?|soutenue?|""" +
            """offerte?|proposée?) par|sponsorisée? par|notre sponsor|nos sponsors|le sponsor de|""" +
            """collaboration commerciale|communication commerciale""",
        code = """(?:avec|utilisez|grâce au|via) (?:le |notre |mon )?code|codes? (?:promo|promotionnels?|de """ +
            """réduction)""",
        offer = """\d+ ?(?:%|pour ?cent|euros?) (?:de (?:réduction|remise)|offerts?)|essai gratuit|essayez """ +
            """gratuitement|premier mois (?:offert|gratuit)|livraison (?:offerte|gratuite)""",
        disclaimer = """voir conditions|offre soumise à conditions|jouer comporte des risques|pour votre santé""",
        url = """[\w-]{2,}\.(?:fr|be|ca)|point (?:fr|com)|slash [\w-]+""",
        contact = """écrivez-nous|écrivez nous|nous écrire""",
        chapter = """publicités?|pub|sponsors?|partenariat""",
    ),
    people = PeoplePhrases(
        guest =
        """invitée?s? ?:|l['’]invitée?(?: [^.:\n]{1,40}?)? est|""" +
            """(?:notre|mon|l['’]) ?invitée?(?: du jour| de la semaine)?(?: est)?|entretien """ +
            """avec|interview (?:de|avec)|en conversation avec|nous recevons|je reçois|on reçoit""",
        host = """animée? par|présentée? par|présentation ?:|animation ?:""",
        self = "je suis|je m'appelle|je m’appelle|moi c'est|moi c’est",
        opening = "ici|c'est|c’est",
        welcome = "bienvenue",
        speaker = """Locuteur|Locutrice|Intervenante?|Interlocuteur""",
    ),
    refusal = "désolé|je suis désolé|je ne peux pas|je ne suis pas en mesure|malheureusement",
    follow = """abonnez[- ]vous|suivez[- ]nous|soutenez[- ](?:nous|le podcast)""",
)

internal val SPANISH = Lexicon(
    function = "el la los las y es son no yo tú nosotros ellos un una unos de del en para con que qué pero si " +
        "por como muy también está",
    filler = "ahí ahora al algo alguien algún alguna algunos allí antes aquí así aunque año años bien bueno " +
        "cada casi claro cómo cosa cosas creo cual cuando cuándo cuenta da dar decir dice dicho digo " +
        "donde dónde dos ella ellas entonces entre era eran eres esa esas ese eso esos esta estaba " +
        "estamos están estar estas este esto estos estoy fue gente gracias había hace hacer hacia han has " +
        "hasta hay he hemos hola hoy igual incluso ir jamás le les lo luego más me mejor menos mi mis " +
        "mismo momento mucha mucho muchos mundo nada nadie ni ningún nos nuestra nuestro nunca o otra " +
        "otro otros parece parte poco poder podemos porque pues puede pueden puedo quién quiere quiero " +
        "realmente sabe sabes se sea según ser será sí sido siempre sin sino sobre solo sólo somos soy su " +
        "sus tal tampoco tan tanto te tener tengo tenemos ti tiempo tiene tienen todo toda todos todas " +
        "trabajo tu tus unas usted va vale vamos van ver verdad vez veces vida voy ya",
    ad = "Publicidad",
    ads = AdPhrases(
        sponsor = """(?:episodio|programa|pódcast|podcast) (?:está |es )?(?:patrocinado|presentado|ofrecido) por|""" +
            """patrocinad[oa] por|nuestros? patrocinador(?:es)?|el patrocinador de|publicidad pagada|""" +
            """colaboración pagada""",
        code = """(?:con|usa|usando|utiliza|introduce|usad) (?:el |nuestro |mi )?código|códigos? """ +
            """(?:promocional(?:es)?|de descuento)|cupón de descuento""",
        offer = """\d+ ?(?:%|por ciento) de descuento|prueba (?:gratuita|gratis)|primer mes gratis|envío gratis""",
        disclaimer = """(?:aplican|sujeto a) (?:términos y )?condiciones|consulta (?:las )?condiciones|juega con """ +
            """responsabilidad""",
        url = """[\w-]{2,}\.(?:es|mx|ar|cl)|punto (?:es|com)|barra [\w-]+""",
        contact = """escríbenos|escribidnos|escríbanos""",
        chapter = """publicidad|patrocinador(?:es)?|anuncios?|publi""",
    ),
    people = PeoplePhrases(
        guest = """invitad[oa]s?:|(?:nuestr[oa]|mi) invitad[oa](?: de hoy)?(?: es)?|entrevista (?:a|con)|en """ +
            """conversación con|conversamos con|hablamos con|charlamos con|nos acompaña""",
        host = """presentad[oa] por|conducid[oa] por|presenta:|conduce:|presentación:|anfitri(?:ón|ona|ones):""",
        self = "soy|me llamo|mi nombre es",
        opening = "aquí|les habla|os habla",
        welcome = "bienvenidos bienvenidas bienvenido bienvenida",
        speaker = """Hablante|Orador(?:a)?|Locutor(?:a)?|Participante|Interlocutor(?:a)?""",
    ),
    refusal = "lo siento|no puedo|lamentablemente|desafortunadamente",
    follow = """suscríbete|suscribíos|suscríbanse|síguenos|apóyanos""",
)

internal val ITALIAN = Lexicon(
    function = "il lo la gli le e è sono non io tu noi voi loro un una di del della in per con che ma se come " +
        "anche questo molto sì",
    filler = "abbiamo adesso ai al alla alle allo allora altra altre altri altro anni anno appunto avere aveva " +
        "avevano avete bene ben beh c'è certo chi ci ciò cioè circa comunque cosa cose cosi così cui da " +
        "dai dal dalla dalle dei delle dello dentro deve dice dico dire diciamo dopo dove due ecco era " +
        "erano essere esempio fa fare fatto fino forse fra fu già giorno giusto gente grazie ha hai hanno " +
        "ho infatti insieme insomma invece l'ha lei li lì lui magari mai meno mentre mi mia mio modo " +
        "momento nei nel nella nelle nessuno niente nostra nostro nulla o ogni ok oppure ora parte però " +
        "perché persone più poco poi possiamo posso praticamente prima proprio può qua quale qualche " +
        "qualcosa quando quanto quasi quella quelle quelli quello questa queste questi qui quindi sa sei " +
        "sempre senza si sia siamo solo sopra soprattutto sta stata stato stessa stesso su sua sue sul " +
        "sulla suo tanto te tempo ti tra troppo tutta tutte tutti tutto un'altra uno va vabbè vedere " +
        "verso vi viene volta volte vuole",
    ad = "Pubblicità",
    ads = AdPhrases(
        sponsor = """(?:episodio|puntata|podcast) (?:è |viene )?(?:sponsorizzat[oa]|offert[oa]|presentat[oa]) """ +
            """da(?:l|lla|gli|i|ll['’]\p{L}+)?|sponsorizzat[oa] da(?:l|lla)?|(?:il nostro|i nostri|lo) """ +
            """sponsor|contenuto sponsorizzato""",
        code = """(?:con|usa|usate|usando|inserisci|inserite|utilizza) (?:il )?(?:nostro )?codice|codice """ +
            """(?:sconto|promo|promozionale)""",
        offer = """\d+ ?(?:%|per cento) di sconto|sconto del \d+|prova gratuita|prova(?:lo|la)? gratis|primo """ +
            """mese gratis|spedizione gratuita""",
        disclaimer = """termini e condizioni|messaggio pubblicitario|gioca responsabilmente|leggere attentamente""",
        url = """[\w-]{2,}\.it|punto (?:it|com)""",
        contact = """scriveteci|scrivici""",
        chapter = """pubblicità|sponsor|spot""",
    ),
    people = PeoplePhrases(
        guest = """ospit[ei]:|(?:il nostro|la nostra|il mio|la mia) ospite(?: di oggi)?(?: è)?|ospite di oggi è|""" +
            """intervista (?:a|con)|in conversazione con""",
        host = """condott[oa] da|presentat[oa] da|conduce:|conduttor(?:e|i):|conduttrice:|a cura di""",
        self = "io sono|mi chiamo|il mio nome è",
        opening = "sono|qui",
        welcome = "benvenuti benvenute benvenuto bentornati",
        speaker = """Relatore|Interlocutore|Parlante""",
    ),
    refusal = "mi dispiace|non posso|purtroppo",
    follow = """iscriviti|iscrivetevi|seguici|seguiteci|sostienici|sosteneteci""",
)

internal val PORTUGUESE = Lexicon(
    function = "o a os as e é são não eu tu nós eles um uma de do da em para com que mas se como também muito " +
        "está isso",
    filler = "ah ainda agora ai aí algo alguém algum alguma alguns ano anos antes ao aos apenas aquela aquele " +
        "aquilo aqui assim até bem bom cada cara casa claro coisa coisas conta daí dar das depois desde " +
        "dessa desse deste dia dizer diz dois dos duas ela elas ele entre então era eram essa essas esse " +
        "esses esta estamos estão estar estava este estou exatamente faz fazer foi for foram gente gostar " +
        "grande há hoje isto já la lá lhe lo mais me meio melhor menos mesmo meu minha momento muita " +
        "muitas muitos mundo na nada nas né nem nenhum ninguém no nos nossa nosso num numa nunca obrigado " +
        "onde ou outra outras outro outros parece parte pela pelo pensar pessoa pessoas pode podem poder " +
        "porque pouco pra primeira primeiro pro qual quando quanto quase quem quer querer quero realmente " +
        "sabe saber sei seja sem sempre sendo ser será seu seus só sobre sou sua suas tá talvez tal tanto " +
        "tão tem têm tempo tenho ter teve tinha tipo toda todas todo todos trabalho tudo uns vai vamos " +
        "vão ver verdade vez vezes vida você vocês vou",
    ad = "Publicidade",
    ads = AdPhrases(
        sponsor = """(?:episódio|programa|podcast) (?:é |foi )?(?:patrocinado|oferecido|apresentado|apoiado) """ +
            """(?:por|pel[oa]s?)|patrocinad[oa] (?:por|pel[oa]s?)|noss[oa]s? patrocinador(?:es|as?)?|""" +
            """conteúdo patrocinado|parceria paga""",
        code = """(?:com|use|usa|usando|utilize|utiliza) (?:o )?(?:nosso )?(?:código|cupom|cupão)|(?:código|""" +
            """cupom|cupão) (?:promocional|de desconto)""",
        offer = """\d+ ?(?:%|por cento) de desconto|teste (?:gr[aá]tis|gratuito)|experimente gr[aá]tis|primeiro """ +
            """mês gr[aá]tis|frete gr[aá]tis""",
        disclaimer = """consulte (?:os |as )?(?:termos|condições)|jogue com responsabilidade|beba com moderação""",
        url = """[\w-]{2,}\.(?:com\.)?(?:br|pt)|ponto (?:com|pt|br)|barra [\w-]+""",
        contact = """escreva para|escrevam para|mande um e-?mail""",
        chapter = """publicidade|patroc[ií]nios?|patrocinador(?:es)?|anúncios?|publi""",
    ),
    people = PeoplePhrases(
        guest = """convidad[oa]s?:|(?:noss[oa]|meu|minha) convidad[oa](?: de hoje)?(?: é)?|entrevista com|""" +
            """conversa com|conversamos com|recebemos""",
        host = """apresentad[oa] por|apresentação:|apresentador(?:a|es)?:|anfitriã(?:o)?:""",
        self = "eu sou|eu sou o|eu sou a|sou o|sou a|me chamo|chamo-me|meu nome é|o meu nome é",
        opening = "aqui é|aqui é o|aqui é a|aqui fala",
        welcome = "bem-vindos bem-vindas bem-vindo bem-vinda",
        speaker = """Falante|Orador(?:a)?|Locutor(?:a)?|Participante|Interlocutor(?:a)?""",
    ),
    refusal = "desculpe|sinto muito|não posso|infelizmente|lamento",
    follow = """inscreva-se|inscrevam-se|subscreve|subscrevam|siga-nos|sigam-nos|apoie""",
)

internal val ROMANIAN = Lexicon(
    function = "și este sunt nu eu tu noi voi ei ea un o de la în pe cu să că care dar dacă ce ca mai foarte " +
        "din pentru",
    filler = "acest această aceste acestea acesta acolo acum adică ai aia aici al ale am an ani apoi aproape " +
        "are asta astea astfel așa atât atunci avea avem au bine bun când cam cât căci către ceva cine " +
        "cineva cred cum da deci deja despre doar două după ele era erau exact fac face facem fel fi fie " +
        "fiecare fost habar iar îl îmi încă într-o într-un înainte îți lor lucru lucruri lui lume mă mea " +
        "mei mereu meu mult multă multe mulți nici niște noastră nostru nimic niciodată oamenii oameni ok " +
        "ori oricum parte până pare poate pot prea prin puțin sau se sigur sa sale spus spune spun sub su " +
        "sunteți suntem tot toată toate toți trebuie tău una unde unei unor unui va văd vă vreau vrea zic " +
        "zice zi",
    ad = "Publicitate",
    ads = AdPhrases(
        sponsor = """(?:episod(?:ul)?|podcast(?:ul)?|emisiunea) (?:este |e )?(?:sponsorizată?|susținută?|""" +
            """oferită?) de|sponsorizată? de|sponsorul nostru|sponsorii noștri|sponsorul (?:episodului|""" +
            """podcastului)""",
        code = """(?:cu|folosește|folosiți|folosind) codul|cod(?:ul)? (?:de reducere|promoțional|promo)""",
        offer = """\d+ ?(?:%|la sută) reducere|reducere de \d+|perioadă de probă gratuită|prima lună gratuită|""" +
            """transport gratuit""",
        disclaimer = """se aplică termeni|termeni și condiții""",
        url = """[\w-]{2,}\.ro|punct (?:ro|com)""",
        contact = """scrieți-ne|scrie-ne""",
        chapter = """publicitate|reclam[ăe]|sponsori?""",
    ),
    people = PeoplePhrases(
        guest = """invitat(?:ă|ul|a|ți)?:|invitat(?:ul|a) (?:nostru|noastră|meu|mea|ediției)(?: este| e)?|""" +
            """interviu cu|în dialog cu|de vorbă cu""",
        host = """gazda?:|moderator:|realizator:|prezentată? de|moderată? de""",
        self = "eu sunt|mă numesc|numele meu este|mă cheamă",
        opening = "sunt|aici",
        welcome = "bun-venit bineveniți",
        speaker = """Vorbitor(?:ul)?|Participant""",
    ),
    refusal = "îmi pare rău|nu pot|din păcate",
    follow = """abonați-vă|abonează-te|urmăriți-ne|urmărește-ne""",
)

internal val CATALAN = Lexicon(
    function = "el la els les i és són no jo tu nosaltres un una de del en per amb que què però si com molt " +
        "també està aquest perquè",
    filler = "abans així això aquí ara algú algun alguna bé cada cap clar coses cosa crec dir dic diu doncs " +
        "dos ell ella ells encara era eren ets fa fan fer fins gent gràcies ha han hi ho home li llavors " +
        "més meu meva mateix mentre mica molta molts res nostra nostre o on pot poder poc quan quin " +
        "sempre sense ser seu seva només sobre soc som tan tant temps tenim tenir té tot tota tots totes " +
        "van va vaig veure vegada vegades veritat vol vull ja",
    ad = "Publicitat",
    ads = AdPhrases(
        sponsor = """(?:episodi|programa|podcast|pòdcast) (?:està |és )?(?:patrocinat|ofert) per|patrocinat per|""" +
            """el nostre patrocinador|els nostres patrocinadors""",
        code = """(?:amb|fes servir|utilitza|fent servir) el codi|codi (?:promocional|de descompte)""",
        offer = """\d+ ?(?:%|per cent) de descompte|prova gratuïta|primer mes gratis|enviament gratuït""",
        url = """[\w-]{2,}\.cat|punt (?:cat|com)""",
        contact = """escriviu-nos|escriu-nos""",
        chapter = """publicitat|patrocinadors?|anuncis?""",
    ),
    people = PeoplePhrases(
        guest = """convidad[ao]s?:|convidats:|convidat:|(?:el nostre convidat|la nostra convidada)(?: """ +
            """d['’]avui)?(?: és)?|entrevista (?:a|amb)|conversem amb|parlem amb""",
        host = """presentat per|presentada per|conduït per|presenta:|presentació:""",
        self = "soc|em dic|el meu nom és|jo soc",
        opening = "aquí",
        welcome = "benvinguts benvingudes benvingut benvinguda",
        speaker = """Parlant|Locutor(?:a)?|Participant""",
    ),
    refusal = "ho sento|no puc|malauradament",
    follow = """subscriviu-vos|subscriu-te|seguiu-nos|segueix-nos""",
)
