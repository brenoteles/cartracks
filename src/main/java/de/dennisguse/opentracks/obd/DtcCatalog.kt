package de.dennisguse.opentracks.obd

/** Offline Brazilian-Portuguese catalog of standard SAE J2012 OBD-II trouble codes. */
object DtcCatalog {

    /** Descrição em português do Brasil, curta (até ~70 caracteres), para o código (ex.: "P0133"). Nunca nula: códigos desconhecidos recebem uma descrição genérica pela faixa. */
    fun describe(code: String): String {
        val c = norm(code)
        DESCRIPTIONS[c]?.let { return it }
        if (c.length >= 2 && (c[1] == '1' || c[1] == '3')) {
            return "Código específico da Toyota (${system(c)})"
        }
        return when (c.firstOrNull()) {
            'P' -> when (c.getOrNull(2)) {
                '0', '1', '2' -> "Falha de mistura ou medição de ar/combustível"
                '3' -> "Falha no sistema de ignição ou combustão"
                '4' -> "Falha no sistema de controle de emissões"
                '5' -> "Falha de velocidade, marcha lenta ou entrada auxiliar"
                '6' -> "Falha no módulo de controle (ECU) ou saídas"
                '7', '8', '9', 'A', 'B', 'C' -> "Falha no sistema de transmissão"
                else -> "Falha no trem de força (powertrain)"
            }
            'C' -> "Falha no sistema de chassi (ABS, direção ou suspensão)"
            'B' -> "Falha no sistema de carroceria (airbag, conforto ou iluminação)"
            'U' -> "Falha na rede de comunicação entre módulos (CAN)"
            else -> "Código de falha desconhecido"
        }
    }

    /** Sistema afetado, ex.: "Mistura ar/combustível", "Ignição / falha de combustão", "Controle de emissões", "Velocidade e marcha lenta", "Módulo de controle (ECU)", "Transmissão", "Chassi", "Carroceria", "Rede de comunicação". */
    fun system(code: String): String {
        val c = norm(code)
        return when (c.firstOrNull()) {
            'P' -> when (c.getOrNull(2)) {
                '0', '1', '2' -> "Mistura ar/combustível"
                '3' -> "Ignição / falha de combustão"
                '4' -> "Controle de emissões"
                '5' -> "Velocidade e marcha lenta"
                '6' -> "Módulo de controle (ECU)"
                '7', '8', '9', 'A', 'B', 'C' -> "Transmissão"
                else -> "Módulo de controle (ECU)"
            }
            'C' -> "Chassi"
            'B' -> "Carroceria"
            'U' -> "Rede de comunicação"
            else -> "Módulo de controle (ECU)"
        }
    }

    /** true para códigos que pedem atenção imediata (ex.: falha de combustão P0300–P0304 que pode danificar o catalisador, superaquecimento P0217, pressão de óleo). */
    fun isSevere(code: String): Boolean {
        val c = norm(code)
        return c in SEVERE_CODES
    }

    /** Dica prática curta em português (pode ser null) para os códigos mais comuns, ex.: P0171 "Verifique entrada falsa de ar e o sensor MAF". */
    fun hint(code: String): String? = HINTS[norm(code)]

    private fun norm(code: String): String = code.replace(" ", "").trim().uppercase()

    private val SEVERE_CODES = setOf(
        "P0016", "P0017", "P0018", "P0019",
        "P0087", "P0088",
        "P0117",
        "P0200", "P0201", "P0202", "P0203", "P0204",
        "P0217", "P0218", "P0219",
        "P0230",
        "P0300", "P0301", "P0302", "P0303", "P0304", "P0316",
        "P0335", "P0336", "P0337", "P0338", "P0339",
        "P0350", "P0351", "P0352", "P0353", "P0354",
        "P0520", "P0521", "P0522", "P0523", "P0524",
        "P0562", "P0563",
        "P0601", "P0602", "P0603", "P0604", "P0605", "P0606",
        "P2100", "P2101", "P2104", "P2105", "P2106", "P2110", "P2111", "P2112", "P2118", "P2119",
        "U0001", "U0100", "U0101", "U0121"
    )

    private val HINTS = mapOf(
        "P0010" to "Verifique o conector da válvula solenoide VVT (OCV) e o nível/qualidade do óleo do motor.",
        "P0011" to "Verifique óleo vencido ou baixo, peneira da válvula VVT suja e sincronismo da corrente.",
        "P0012" to "Troque o óleo se estiver velho, limpe a válvula VVT (OCV) e cheque a pressão de óleo.",
        "P0016" to "Pare e verifique o sincronismo da corrente de comando e os sensores CKP/CMP.",
        "P0030" to "Meça a resistência do aquecedor da sonda pré-catalisador e o fusível de alimentação.",
        "P0087" to "Meça a pressão da linha de combustível; cheque bomba, pré-filtro e regulador de pressão.",
        "P0100" to "Inspecione o conector do MAF e limpe o filamento com spray limpa-contato específico.",
        "P0101" to "Limpe o sensor MAF, confira o filtro de ar e procure rasgos no mangote de admissão.",
        "P0102" to "Sinal baixo no MAF: cheque se o conector está solto ou se há entrada falsa de ar após o MAF.",
        "P0107" to "Verifique o sensor MAP, chicote elétrico e possíveis curtos ao terra na referência de 5 V.",
        "P0113" to "No Etios o sensor IAT é integrado ao MAF; verifique se o plugue do MAF foi desconectado.",
        "P0115" to "Verifique o conector e o sensor de temperatura da água (ECT) no cabeçote.",
        "P0117" to "Sinal indica alta temperatura ou curto no sensor ECT; confira o líquido de arrefecimento.",
        "P0118" to "Circuito aberto no sensor ECT; verifique o plugue desconectado ou fio rompido.",
        "P0120" to "Verifique o conector do corpo de borboleta (TBI) e as pistas do sensor TPS.",
        "P0128" to "Válvula termostática possivelmente travada aberta ou sensor de temperatura (ECT) impreciso.",
        "P0130" to "Verifique o chicote e o conector da sonda lambda pré-catalisador (sensor 1).",
        "P0131" to "Tensão baixa na sonda 1: procure entrada falsa de ar ou baixa pressão de combustível.",
        "P0132" to "Tensão alta na sonda 1: verifique bicos gotejando ou excesso de combustível.",
        "P0133" to "Sonda lambda pré-catalisador lenta; cheque vazamentos no escape ou substitua o sensor.",
        "P0134" to "Sonda 1 sem sinal: verifique aquecedor da sonda, fiação e aterramento.",
        "P0135" to "Resistência do aquecedor da sonda 1 queimada ou fusível aberto; meça com multímetro.",
        "P0136" to "Verifique a sonda pós-catalisador (sensor 2) e seu chicote sob o assoalho.",
        "P0141" to "Aquecedor da sonda pós-catalisador aberto; meça a resistência nos pinos do aquecedor.",
        "P0171" to "Verifique entrada falsa de ar, sensor MAF sujo e pressão da bomba de combustível.",
        "P0172" to "Verifique bicos injetores gotejando, filtro de ar sujo e aprendizado do combustível flex.",
        "P0176" to "Refaça o aprendizado de combustível (A/F) via scanner após abastecer e andar alguns km.",
        "P0200" to "Verifique alimentação positiva dos bicos injetores, relé de injeção e chicote.",
        "P0201" to "Meça a resistência do bico injetor do cilindro 1 e o pulso no conector.",
        "P0202" to "Meça a resistência do bico injetor do cilindro 2 e o pulso no conector.",
        "P0203" to "Meça a resistência do bico injetor do cilindro 3 e o pulso no conector.",
        "P0204" to "Meça a resistência do bico injetor do cilindro 4 e o pulso no conector.",
        "P0217" to "PARE O CARRO IMEDIATAMENTE. Confira o nível do arrefecimento, ventoinha e vazamentos.",
        "P0230" to "Verifique o relé e o fusível da bomba de combustível e a fiação até o tanque.",
        "P0300" to "Evite acelerar forte (risco ao catalisador); verifique velas, bobinas, bicos e combustível.",
        "P0301" to "Inverta a bobina do cilindro 1 com outro cilindro para testar; cheque a vela e o bico 1.",
        "P0302" to "Inverta a bobina do cilindro 2 com outro cilindro para testar; cheque a vela e o bico 2.",
        "P0303" to "Inverta a bobina do cilindro 3 com outro cilindro para testar; cheque a vela e o bico 3.",
        "P0304" to "Inverta a bobina do cilindro 4 com outro cilindro para testar; cheque a vela e o bico 4.",
        "P0325" to "Verifique o sensor de detonação no bloco do motor, torque de aperto e chicote.",
        "P0335" to "Verifique o sensor de rotação (CKP), seu conector e a roda fônica do virabrequim.",
        "P0340" to "Verifique o sensor de fase do comando (CMP), fiação e sincronismo do motor.",
        "P0351" to "Verifique a bobina individual do cilindro 1 e o conector de 4 vias (costuma ressecar).",
        "P0352" to "Verifique a bobina individual do cilindro 2 e o conector de 4 vias.",
        "P0353" to "Verifique a bobina individual do cilindro 3 e o conector de 4 vias.",
        "P0354" to "Verifique a bobina individual do cilindro 4 e o conector de 4 vias.",
        "P0380" to "Confira o sistema auxiliar de partida a frio (relé, solenoides ou reservatório/aquecedor).",
        "P0401" to "Limpe a válvula EGR e as galerias de recirculação de gases obstruídas por carvão.",
        "P0420" to "Teste a oscilação das sondas 1 e 2, procure furos no escape e avalie o catalisador.",
        "P0440" to "Confira a vedação da tampa do tanque de combustível e as mangueiras do cânister.",
        "P0441" to "Teste a válvula solenoide de purga do cânister (EVAP) e mangueiras ressecadas.",
        "P0455" to "Verifique se a tampa do tanque está frouxa ou com a borracha de vedação danificada.",
        "P0480" to "Verifique os relés, fusível e o motor do eletroventilador do radiador.",
        "P0500" to "Verifique o sinal de velocidade vindo do módulo ABS ou sensor VSS na caixa.",
        "P0505" to "Limpe o corpo de borboleta (TBI) carbonizado e procure entradas falsas de ar.",
        "P0506" to "Rotação baixa na lenta: limpe o corpo de borboleta (TBI) e faça o reaprendizado.",
        "P0507" to "Rotação alta na lenta: procure entrada falsa de ar no coletor ou mangueira do cânister/freio.",
        "P0520" to "PARE e confira o nível de óleo do motor, a cebolinha de óleo e a pressão real com manômetro.",
        "P0524" to "PARE O MOTOR IMEDIATAMENTE. Pressão de óleo crítica; verifique nível e bomba de óleo.",
        "P0560" to "Meça a tensão da bateria e do alternador; limpe os polos e o cabo de aterramento.",
        "P0562" to "Tensão baixa: teste a bateria e o alternador (com motor ligado deve marcar 13,5 a 14,5 V).",
        "P0563" to "Tensão alta: regulador de tensão do alternador em falha (risco de queimar módulos).",
        "P0606" to "Verifique alimentação e aterramentos da ECU antes de condenar o módulo de injeção.",
        "P2100" to "Verifique o conector do corpo de borboleta eletrônico (TBI) e o fusível do atuador ETCS.",
        "P2101" to "Limpe a borboleta motorizada (TBI) e verifique se a portinhola move-se sem enroscar.",
        "P2111" to "Corpo de borboleta travado aberto; limpe a carbonização ou substitua o TBI.",
        "P2112" to "Corpo de borboleta travado fechado; inspecione a mola de retorno e o motor do TBI.",
        "P2118" to "Confira o fusível ETCS na caixa do cofre do motor e o conector do corpo de borboleta.",
        "P2119" to "Descarbonize o corpo de borboleta eletrônico (TBI) e apague a memória para reaprendizado.",
        "P2135" to "Mau contato no plugue do TBI ou desgaste nas pistas dos sensores TPS 1 e 2.",
        "P2138" to "Verifique o conector do pedal do acelerador eletrônico (APP) e a presença de umidade.",
        "U0100" to "Verifique cabos da rede CAN, relé principal e alimentação da ECU do motor.",
        "U0101" to "Verifique o conector e a alimentação do módulo de controle da transmissão (TCM).",
        "U0121" to "Verifique os fusíveis do módulo ABS e a continuidade do par trançado da rede CAN.",
        "U0155" to "Verifique o conector traseiro do painel de instrumentos e os fusíveis internos."
    )

    private val DESCRIPTIONS = mapOf(
        // VVT / camshaft timing (P0010–P0024)
        "P0010" to "Atuador do comando variável (VVT) admissão B1: falha no circuito",
        "P0011" to "Posição do comando (VVT) admissão B1: avanço excessivo",
        "P0012" to "Posição do comando (VVT) admissão B1: atraso excessivo",
        "P0013" to "Atuador do comando variável (VVT) escape B1: falha no circuito",
        "P0014" to "Posição do comando (VVT) escape B1: avanço excessivo",
        "P0015" to "Posição do comando (VVT) escape B1: atraso excessivo",
        "P0016" to "Falta de sincronismo entre virabrequim e comando de admissão B1",
        "P0017" to "Falta de sincronismo entre virabrequim e comando de escape B1",
        "P0018" to "Falta de sincronismo entre virabrequim e comando de admissão B2",
        "P0019" to "Falta de sincronismo entre virabrequim e comando de escape B2",
        "P0020" to "Atuador do comando variável (VVT) admissão B2: falha no circuito",
        "P0021" to "Posição do comando (VVT) admissão B2: avanço excessivo",
        "P0022" to "Posição do comando (VVT) admissão B2: atraso excessivo",
        "P0023" to "Atuador do comando variável (VVT) escape B2: falha no circuito",
        "P0024" to "Posição do comando (VVT) escape B2: avanço excessivo",

        // O2 heater & fuel pressure (P0030–P0092)
        "P0030" to "Aquecedor da sonda lambda (banco 1, sensor 1): falha no circuito",
        "P0031" to "Aquecedor da sonda lambda (banco 1, sensor 1): tensão baixa",
        "P0032" to "Aquecedor da sonda lambda (banco 1, sensor 1): tensão alta",
        "P0036" to "Aquecedor da sonda lambda (banco 1, sensor 2): falha no circuito",
        "P0037" to "Aquecedor da sonda lambda (banco 1, sensor 2): tensão baixa",
        "P0038" to "Aquecedor da sonda lambda (banco 1, sensor 2): tensão alta",
        "P0050" to "Aquecedor da sonda lambda (banco 2, sensor 1): falha no circuito",
        "P0053" to "Resistência do aquecedor da sonda lambda (B1S1) fora da faixa",
        "P0054" to "Resistência do aquecedor da sonda lambda (B1S2) fora da faixa",
        "P0068" to "Correlação incorreta entre MAP/MAF e posição da borboleta",
        "P0087" to "Pressão da linha de combustível muito baixa",
        "P0088" to "Pressão da linha de combustível muito alta",
        "P0089" to "Regulador de pressão de combustível: desempenho fora da faixa",
        "P0090" to "Solenoide do regulador de combustível: circuito aberto",
        "P0091" to "Solenoide do regulador de combustível: curto ao terra",
        "P0092" to "Solenoide do regulador de combustível: curto ao positivo",

        // MAF, MAP, IAT, ECT, TPS, Thermostat (P0100–P0128)
        "P0100" to "Sensor de fluxo de ar (MAF): falha no circuito",
        "P0101" to "Sensor de fluxo de ar (MAF): leitura fora da faixa",
        "P0102" to "Sensor de fluxo de ar (MAF): sinal baixo",
        "P0103" to "Sensor de fluxo de ar (MAF): sinal alto",
        "P0104" to "Sensor de fluxo de ar (MAF): sinal intermitente",
        "P0105" to "Sensor de pressão absoluta do coletor (MAP): falha no circuito",
        "P0106" to "Sensor de pressão do coletor (MAP): leitura fora da faixa",
        "P0107" to "Sensor de pressão do coletor (MAP): sinal baixo",
        "P0108" to "Sensor de pressão do coletor (MAP): sinal alto",
        "P0109" to "Sensor de pressão do coletor (MAP): sinal intermitente",
        "P0110" to "Sensor de temperatura do ar da admissão (IAT): falha no circuito",
        "P0111" to "Sensor de temperatura do ar (IAT): leitura fora da faixa",
        "P0112" to "Sensor de temperatura do ar (IAT): sinal baixo (temp. alta)",
        "P0113" to "Sensor de temperatura do ar (IAT): sinal alto (circuito aberto)",
        "P0114" to "Sensor de temperatura do ar (IAT): sinal intermitente",
        "P0115" to "Sensor de temperatura do motor (ECT): falha no circuito",
        "P0116" to "Sensor de temperatura do motor (ECT): leitura fora da faixa",
        "P0117" to "Sensor de temperatura do motor (ECT): sinal baixo (temp. alta)",
        "P0118" to "Sensor de temperatura do motor (ECT): sinal alto (aberto)",
        "P0119" to "Sensor de temperatura do motor (ECT): sinal intermitente",
        "P0120" to "Sensor de posição da borboleta (TPS) A: falha no circuito",
        "P0121" to "Sensor de posição da borboleta (TPS) A: leitura fora da faixa",
        "P0122" to "Sensor de posição da borboleta (TPS) A: sinal baixo",
        "P0123" to "Sensor de posição da borboleta (TPS) A: sinal alto",
        "P0124" to "Sensor de posição da borboleta (TPS) A: sinal intermitente",
        "P0125" to "Temperatura insuficiente para controle de combustível fechado",
        "P0128" to "Temperatura do motor abaixo da faixa da válvula termostática",

        // Oxygen sensors (P0130–P0167)
        "P0130" to "Sonda lambda (banco 1, sensor 1): falha no circuito",
        "P0131" to "Sonda lambda (banco 1, sensor 1): tensão baixa (mistura pobre)",
        "P0132" to "Sonda lambda (banco 1, sensor 1): tensão alta (mistura rica)",
        "P0133" to "Sonda lambda (banco 1, sensor 1): resposta lenta",
        "P0134" to "Sonda lambda (banco 1, sensor 1): sem atividade detectada",
        "P0135" to "Aquecedor da sonda lambda (banco 1, sensor 1): falha no circuito",
        "P0136" to "Sonda lambda pós-catalisador (banco 1, sensor 2): falha",
        "P0137" to "Sonda lambda (banco 1, sensor 2): tensão baixa",
        "P0138" to "Sonda lambda (banco 1, sensor 2): tensão alta",
        "P0139" to "Sonda lambda (banco 1, sensor 2): resposta lenta",
        "P0140" to "Sonda lambda (banco 1, sensor 2): sem atividade detectada",
        "P0141" to "Aquecedor da sonda lambda (banco 1, sensor 2): falha no circuito",
        "P0142" to "Sonda lambda (banco 1, sensor 3): falha no circuito",
        "P0143" to "Sonda lambda (banco 1, sensor 3): tensão baixa",
        "P0144" to "Sonda lambda (banco 1, sensor 3): tensão alta",
        "P0145" to "Sonda lambda (banco 1, sensor 3): resposta lenta",
        "P0146" to "Sonda lambda (banco 1, sensor 3): sem atividade detectada",
        "P0147" to "Aquecedor da sonda lambda (banco 1, sensor 3): falha no circuito",
        "P0150" to "Sonda lambda (banco 2, sensor 1): falha no circuito",
        "P0151" to "Sonda lambda (banco 2, sensor 1): tensão baixa",
        "P0152" to "Sonda lambda (banco 2, sensor 1): tensão alta",
        "P0153" to "Sonda lambda (banco 2, sensor 1): resposta lenta",
        "P0154" to "Sonda lambda (banco 2, sensor 1): sem atividade detectada",
        "P0155" to "Aquecedor da sonda lambda (banco 2, sensor 1): falha no circuito",
        "P0156" to "Sonda lambda (banco 2, sensor 2): falha no circuito",
        "P0157" to "Sonda lambda (banco 2, sensor 2): tensão baixa",
        "P0158" to "Sonda lambda (banco 2, sensor 2): tensão alta",
        "P0159" to "Sonda lambda (banco 2, sensor 2): resposta lenta",
        "P0160" to "Sonda lambda (banco 2, sensor 2): sem atividade detectada",
        "P0161" to "Aquecedor da sonda lambda (banco 2, sensor 2): falha no circuito",
        "P0162" to "Sonda lambda (banco 2, sensor 3): falha no circuito",
        "P0163" to "Sonda lambda (banco 2, sensor 3): tensão baixa",
        "P0164" to "Sonda lambda (banco 2, sensor 3): tensão alta",
        "P0165" to "Sonda lambda (banco 2, sensor 3): resposta lenta",
        "P0166" to "Sonda lambda (banco 2, sensor 3): sem atividade detectada",
        "P0167" to "Aquecedor da sonda lambda (banco 2, sensor 3): falha no circuito",

        // Fuel trim & flex-fuel ethanol composition/temperature (P0170–P0183)
        "P0170" to "Ajuste de combustível (fuel trim, banco 1): falha no controle",
        "P0171" to "Mistura ar/combustível muito pobre (banco 1)",
        "P0172" to "Mistura ar/combustível muito rica (banco 1)",
        "P0173" to "Ajuste de combustível (fuel trim, banco 2): falha no controle",
        "P0174" to "Mistura ar/combustível muito pobre (banco 2)",
        "P0175" to "Mistura ar/combustível muito rica (banco 2)",
        "P0176" to "Sensor de composição de combustível (flex): falha no circuito",
        "P0177" to "Sensor de composição de combustível (flex): fora da faixa",
        "P0178" to "Sensor de composição de combustível (flex): sinal baixo",
        "P0179" to "Sensor de composição de combustível (flex): sinal alto",
        "P0180" to "Sensor de temperatura do combustível A: falha no circuito",
        "P0181" to "Sensor de temperatura do combustível A: leitura fora da faixa",
        "P0182" to "Sensor de temperatura do combustível A: sinal baixo",
        "P0183" to "Sensor de temperatura do combustível A: sinal alto",

        // Injectors, overheating, TPS B, fuel pump (P0200–P0271)
        "P0200" to "Circuito dos bicos injetores: falha geral",
        "P0201" to "Bico injetor do cilindro 1: circuito aberto ou falha",
        "P0202" to "Bico injetor do cilindro 2: circuito aberto ou falha",
        "P0203" to "Bico injetor do cilindro 3: circuito aberto ou falha",
        "P0204" to "Bico injetor do cilindro 4: circuito aberto ou falha",
        "P0217" to "Superaquecimento do motor detectado",
        "P0218" to "Superaquecimento do fluido da transmissão",
        "P0219" to "Rotação excessiva do motor (sobregiro)",
        "P0220" to "Sensor de posição da borboleta/pedal (TPS) B: falha no circuito",
        "P0221" to "Sensor de posição da borboleta/pedal (TPS) B: fora da faixa",
        "P0222" to "Sensor de posição da borboleta/pedal (TPS) B: sinal baixo",
        "P0223" to "Sensor de posição da borboleta/pedal (TPS) B: sinal alto",
        "P0230" to "Circuito primário da bomba de combustível: falha elétrica",
        "P0231" to "Circuito secundário da bomba de combustível: tensão baixa",
        "P0232" to "Circuito secundário da bomba de combustível: tensão alta",
        "P0261" to "Bico injetor do cilindro 1: curto ao terra",
        "P0262" to "Bico injetor do cilindro 1: curto ao positivo",
        "P0264" to "Bico injetor do cilindro 2: curto ao terra",
        "P0265" to "Bico injetor do cilindro 2: curto ao positivo",
        "P0267" to "Bico injetor do cilindro 3: curto ao terra",
        "P0268" to "Bico injetor do cilindro 3: curto ao positivo",
        "P0270" to "Bico injetor do cilindro 4: curto ao terra",
        "P0271" to "Bico injetor do cilindro 4: curto ao positivo",

        // Misfires, knock, CKP/CMP, ignition coils, cold-start heater (P0300–P0380)
        "P0300" to "Falha de combustão (misfire) aleatória ou em múltiplos cilindros",
        "P0301" to "Falha de combustão (misfire) no cilindro 1",
        "P0302" to "Falha de combustão (misfire) no cilindro 2",
        "P0303" to "Falha de combustão (misfire) no cilindro 3",
        "P0304" to "Falha de combustão (misfire) no cilindro 4",
        "P0316" to "Falha de combustão detectada na partida (primeiros 1000 giros)",
        "P0325" to "Sensor de detonação (knock) 1 (banco 1): falha no circuito",
        "P0326" to "Sensor de detonação 1 (banco 1): leitura fora da faixa",
        "P0327" to "Sensor de detonação 1 (banco 1): sinal baixo",
        "P0328" to "Sensor de detonação 1 (banco 1): sinal alto",
        "P0330" to "Sensor de detonação 2 (banco 2): falha no circuito",
        "P0335" to "Sensor de rotação do virabrequim (CKP): falha no circuito",
        "P0336" to "Sensor de rotação do virabrequim (CKP): sinal fora da faixa",
        "P0337" to "Sensor de rotação do virabrequim (CKP): sinal baixo",
        "P0338" to "Sensor de rotação do virabrequim (CKP): sinal alto",
        "P0339" to "Sensor de rotação do virabrequim (CKP): sinal intermitente",
        "P0340" to "Sensor de fase do comando de válvulas (CMP) A: falha no circuito",
        "P0341" to "Sensor de fase do comando (CMP) A: leitura fora da faixa",
        "P0342" to "Sensor de fase do comando (CMP) A: sinal baixo",
        "P0343" to "Sensor de fase do comando (CMP) A: sinal alto",
        "P0344" to "Sensor de fase do comando (CMP) A: sinal intermitente",
        "P0345" to "Sensor de fase do comando (CMP) A (banco 2): falha no circuito",
        "P0346" to "Sensor de fase do comando (CMP) A (banco 2): fora da faixa",
        "P0347" to "Sensor de fase do comando (CMP) A (banco 2): sinal baixo",
        "P0348" to "Sensor de fase do comando (CMP) A (banco 2): sinal alto",
        "P0349" to "Sensor de fase do comando (CMP) A (banco 2): intermitente",
        "P0350" to "Bobina de ignição (primário/secundário): falha geral",
        "P0351" to "Bobina de ignição A (cilindro 1): falha no circuito",
        "P0352" to "Bobina de ignição B (cilindro 2): falha no circuito",
        "P0353" to "Bobina de ignição C (cilindro 3): falha no circuito",
        "P0354" to "Bobina de ignição D (cilindro 4): falha no circuito",
        "P0365" to "Sensor de fase do comando de escape (CMP) B: falha no circuito",
        "P0366" to "Sensor de fase do comando de escape (CMP) B: fora da faixa",
        "P0380" to "Circuito de aquecimento de partida a frio: falha",

        // EGR, catalyst, EVAP, fuel level, cooling fans (P0400–P0483)
        "P0400" to "Sistema de recirculação de gases (EGR): fluxo incorreto",
        "P0401" to "Sistema EGR: fluxo insuficiente detectado",
        "P0402" to "Sistema EGR: fluxo excessivo detectado",
        "P0403" to "Solenoide da válvula EGR: falha no circuito",
        "P0404" to "Válvula EGR: posição ou desempenho fora da faixa",
        "P0405" to "Sensor A de posição da válvula EGR: sinal baixo",
        "P0406" to "Sensor A de posição da válvula EGR: sinal alto",
        "P0420" to "Eficiência do catalisador abaixo do limite (banco 1)",
        "P0430" to "Eficiência do catalisador abaixo do limite (banco 2)",
        "P0440" to "Sistema de emissões evaporativas (EVAP): falha geral",
        "P0441" to "Sistema EVAP (cânister): fluxo de purga incorreto",
        "P0442" to "Sistema EVAP: pequeno vazamento detectado",
        "P0443" to "Válvula de purga do cânister (EVAP): falha no circuito",
        "P0444" to "Válvula de purga do cânister (EVAP): circuito aberto",
        "P0445" to "Válvula de purga do cânister (EVAP): circuito em curto",
        "P0446" to "Circuito de controle de ventilação do EVAP: falha",
        "P0447" to "Circuito de ventilação do EVAP: aberto",
        "P0448" to "Circuito de ventilação do EVAP: em curto",
        "P0449" to "Válvula solenoide de ventilação do EVAP: falha no circuito",
        "P0450" to "Sensor de pressão do sistema EVAP: falha no circuito",
        "P0451" to "Sensor de pressão do EVAP: leitura fora da faixa",
        "P0452" to "Sensor de pressão do EVAP: sinal baixo",
        "P0453" to "Sensor de pressão do EVAP: sinal alto",
        "P0454" to "Sensor de pressão do EVAP: sinal intermitente",
        "P0455" to "Sistema EVAP: grande vazamento (ex.: tampa do tanque solta)",
        "P0456" to "Sistema EVAP: microvazamento detectado",
        "P0460" to "Sensor de nível de combustível (boia): falha no circuito",
        "P0461" to "Sensor de nível de combustível: desempenho fora da faixa",
        "P0462" to "Sensor de nível de combustível: sinal baixo",
        "P0463" to "Sensor de nível de combustível: sinal alto",
        "P0480" to "Circuito de controle do eletroventilador (ventoinha) 1: falha",
        "P0481" to "Circuito de controle do eletroventilador (ventoinha) 2: falha",
        "P0482" to "Circuito de controle do eletroventilador (ventoinha) 3: falha",
        "P0483" to "Eletroventilador de arrefecimento: falha de plausibilidade",

        // Vehicle speed, idle, oil pressure, A/C, system voltage (P0500–P0571)
        "P0500" to "Sensor de velocidade do veículo (VSS): sem sinal",
        "P0501" to "Sensor de velocidade do veículo (VSS): leitura fora da faixa",
        "P0502" to "Sensor de velocidade do veículo (VSS): sinal baixo",
        "P0503" to "Sensor de velocidade do veículo (VSS): sinal intermitente",
        "P0504" to "Interruptor do pedal de freio: correlação incorreta A/B",
        "P0505" to "Sistema de controle de marcha lenta: falha",
        "P0506" to "Controle de marcha lenta: rotação abaixo do esperado",
        "P0507" to "Controle de marcha lenta: rotação acima do esperado",
        "P0520" to "Sensor/interruptor de pressão do óleo do motor: falha",
        "P0521" to "Sensor de pressão do óleo do motor: leitura fora da faixa",
        "P0522" to "Sensor de pressão do óleo do motor: tensão baixa",
        "P0523" to "Sensor de pressão do óleo do motor: tensão alta",
        "P0524" to "Pressão do óleo do motor muito baixa",
        "P0530" to "Sensor de pressão do ar-condicionado: falha no circuito",
        "P0532" to "Sensor de pressão do ar-condicionado: sinal baixo",
        "P0533" to "Sensor de pressão do ar-condicionado: sinal alto",
        "P0560" to "Tensão elétrica do sistema (bateria/alternador): falha",
        "P0561" to "Tensão elétrica do sistema instável",
        "P0562" to "Tensão elétrica do sistema baixa (bateria ou alternador)",
        "P0563" to "Tensão elétrica do sistema alta (regulador do alternador)",
        "P0571" to "Interruptor do pedal de freio A: falha no circuito",

        // ECU & sensor reference voltages (P0600–P0685)
        "P0600" to "Comunicação serial interna do módulo (ECU): falha",
        "P0601" to "Módulo de controle do motor (ECU): erro de memória (checksum)",
        "P0602" to "Módulo de controle do motor (ECU): erro de programação",
        "P0603" to "Módulo de controle do motor (ECU): erro na memória KAM",
        "P0604" to "Módulo de controle do motor (ECU): erro na memória RAM",
        "P0605" to "Módulo de controle do motor (ECU): erro na memória ROM",
        "P0606" to "Módulo de controle do motor (ECU): falha no processador",
        "P0607" to "Módulo de controle do motor (ECU): falha de desempenho",
        "P0615" to "Relé do motor de partida: falha no circuito",
        "P0620" to "Circuito de controle do alternador: falha",
        "P0627" to "Controle da bomba de combustível A: circuito aberto",
        "P0641" to "Tensão de referência de 5 V dos sensores (circuito A): aberto",
        "P0642" to "Tensão de referência de 5 V dos sensores (circuito A): baixa",
        "P0643" to "Tensão de referência de 5 V dos sensores (circuito A): alta",
        "P0651" to "Tensão de referência de 5 V dos sensores (circuito B): aberto",
        "P0685" to "Relé principal de alimentação da ECU: circuito aberto",

        // Transmission (P0700–P0755)
        "P0700" to "Sistema de controle da transmissão (TCM): falha",
        "P0705" to "Sensor da alavanca seletora (PRNDL): falha no circuito",
        "P0710" to "Sensor de temperatura do fluido da transmissão: falha",
        "P0715" to "Sensor de rotação de entrada da transmissão: falha",
        "P0720" to "Sensor de rotação de saída da transmissão: falha",
        "P0740" to "Solenoide do conversor de torque (lock-up): falha",
        "P0750" to "Solenoide de mudança A da transmissão: falha",
        "P0755" to "Solenoide de mudança B da transmissão: falha",

        // Electronic throttle control & accelerator pedal (P2100–P2196)
        "P2100" to "Motor atuador da borboleta eletrônica (TBI): circuito aberto",
        "P2101" to "Atuador da borboleta eletrônica (TBI): desempenho fora da faixa",
        "P2102" to "Motor atuador da borboleta eletrônica (TBI): sinal baixo",
        "P2103" to "Motor atuador da borboleta eletrônica (TBI): sinal alto",
        "P2104" to "Sistema da borboleta eletrônica: marcha lenta forçada",
        "P2105" to "Sistema da borboleta eletrônica: desligamento forçado do motor",
        "P2106" to "Sistema da borboleta eletrônica: potência limitada",
        "P2107" to "Processador do módulo da borboleta eletrônica: falha interna",
        "P2108" to "Módulo atuador da borboleta eletrônica: falha de desempenho",
        "P2110" to "Sistema da borboleta eletrônica: rotação limitada forçada",
        "P2111" to "Atuador da borboleta eletrônica (TBI): travado aberto",
        "P2112" to "Atuador da borboleta eletrônica (TBI): travado fechado",
        "P2118" to "Atuador da borboleta eletrônica: corrente fora da faixa",
        "P2119" to "Corpo de borboleta eletrônico (TBI): retorno fora da faixa",
        "P2120" to "Sensor D de posição do pedal do acelerador: falha no circuito",
        "P2121" to "Sensor D de posição do pedal do acelerador: fora da faixa",
        "P2122" to "Sensor D de posição do pedal do acelerador: sinal baixo",
        "P2123" to "Sensor D de posição do pedal do acelerador: sinal alto",
        "P2125" to "Sensor E de posição do pedal do acelerador: falha no circuito",
        "P2127" to "Sensor E de posição do pedal do acelerador: sinal baixo",
        "P2128" to "Sensor E de posição do pedal do acelerador: sinal alto",
        "P2135" to "Correlação incorreta de tensão entre os sensores TPS A e B",
        "P2138" to "Correlação incorreta de tensão entre os sensores D e E do pedal",
        "P2195" to "Sonda lambda (banco 1, sensor 1): sinal travado em mistura pobre",
        "P2196" to "Sonda lambda (banco 1, sensor 1): sinal travado em mistura rica",

        // CAN network communication (U0001–U0164)
        "U0001" to "Barramento CAN de alta velocidade: falha de comunicação",
        "U0100" to "Perda de comunicação com o módulo do motor (ECM/PCM)",
        "U0101" to "Perda de comunicação com o módulo da transmissão (TCM)",
        "U0121" to "Perda de comunicação com o módulo do freio ABS",
        "U0129" to "Perda de comunicação com o módulo do sistema de freios",
        "U0131" to "Perda de comunicação com o módulo da direção elétrica (EPS)",
        "U0140" to "Perda de comunicação com o módulo da carroceria (BCM)",
        "U0151" to "Perda de comunicação com o módulo do airbag (SRS)",
        "U0155" to "Perda de comunicação com o painel de instrumentos (IPC)",
        "U0164" to "Perda de comunicação com o módulo do ar-condicionado (HVAC)"
    )
}
