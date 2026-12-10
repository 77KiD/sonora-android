package org.sonora.personal;

import java.util.Locale;

/**
 * The contributor roles of DDEX, the standard labels deliver credits in. Deezer keys its contributors by these
 * codes in lower case, such as `masteringengineer`, so the list is what turns a key back into words. The codes are
 * DDEX's ContributorRole allowed values, as the desktop lists them (crates/deezer/src/ddex.rs).
 */
final class Ddex {
    private Ddex(){}
    private static final String[] ROLES=(
        "Adapter Architect Arranger Author AuthorInQuotations AuthorOfAfterword Compiler Composer ComposerLyricist "
        +"Conceptor Creator DialogueAuthor Dissertant Engraver Etcher Journalist LandscapeArchitect Librettist "
        +"Lithographer Lyricist MetalEngraver NonLyricAuthor PlateMaker Playwright Reporter Reviewer Rubricator "
        +"ScreenplayAuthor Sculptor SubArranger SubLyricist Translator Woodcutter WoodEngraver "
        +"WriterOfAccompanyingMaterial BookPublisher CopyrightClaimant CopyrightHolder MusicPublisher NewspaperPublisher "
        +"OriginalPublisher PeriodicalPublisher SubPublisher SubstitutedPublisher A+R A+RAdministrator A+RCoordinator "
        +"Accompanyist Actor AdditionalEngineer AdditionalMixingEngineer AdditionalPerformer "
        +"AdditionalProgrammingEngineer AdditionalStudioProducer AnchorPerson AnimalTrainer Animator Annotator Announcer "
        +"AAndRAdministrator AAndRCoordinator Armourer ArtCopyist ArtDirector Artist ArtistBackgroundVocalEngineer "
        +"ArtistManager ArtistVocalEngineer ArtistVocalSecondEngineer AssistantCameraOperator "
        +"AssistantChiefLightingTechnician AssistantConductor AssistantDirector AssistantEditor AssistantEngineer "
        +"AssistantProducer AssistantVisualEditor AssociatedPerformer AssociateProducer AuralTrainer BackgroundVocalist "
        +"BalanceEngineer BandLeader Binder BindingDesigner BookDesigner BookjackDesigner BookplateDesigner BookProducer "
        +"BroadcastAssistant BroadcastJournalist Calligrapher CameraOperator Cantor Carpenter Cartographer Cartoonist "
        +"CastingDirector Causeur Censor ChamberEnsemble ChamberOrchestra ChiefLightingTechnician Choir ChoirMember "
        +"Choreographer Chorus ChorusMaster ChorusMember CircusArtist ClapperLoader ClubDJ CoDirector "
        +"CoExecutiveProducer ColorSeparator Comedian CoMixer CoMixingEngineer Commentator CommissioningBroadcaster "
        +"CompilationProducer ComputerGraphicCreator ComputerProgrammer ConcertMaster Conductor Consultant "
        +"ContinuityChecker Contractor CoProducer Correspondent CostumeDesigner CoverDesigner Dancer Delineator Designer "
        +"DialogueCoach DialogueDirector DigitalAudioWorkstationEngineer DigitalEditingEngineer "
        +"DigitalEditingSecondEngineer Director DirectStreamDigitalEngineer DistributionCompany DJ Draughtsman Dresser "
        +"Dubber Editor EditorInChief EditorOfTheDay Encoder Engineer Ensemble ExecutiveProducer Expert Facsimilist "
        +"FightDirector FilmDirector FilmDistributor FilmEditor FilmProducer FilmSoundEngineer FloorManager FocusPuller "
        +"FoleyArtist FoleyEditor FoleyMixer GraphicArtist GraphicAssistant GraphicDesigner Greensman Grip "
        +"GuestConductor GroupMember Hairdresser HornArranger Illustrator ImmersiveMasteringEngineer "
        +"ImmersiveMixingEngineer InitialProducer InterviewedGuest Interviewer KeyCharacter KeyGrip KeyTalent Leadman "
        +"LeadPerformer LeadVocalist LightingDirector LightingTechnician LocationManager MakeUpArtist Manufacturer "
        +"MasteringEngineer MasteringSecondEngineer MatteArtist Mime Mixer MixingEngineer MixingSecondEngineer "
        +"MusicArranger MusicCopyist MusicDirector MusicGroup Musician Narrator NewsProducer NewsReader Orchestra "
        +"OrchestraMember OriginalArtist OverdubEngineer OverdubSecondEngineer Painter Performer Photographer "
        +"PhotographyDirector PlaybackSinger PostProducer PreProduction PreProductionEngineer "
        +"PreProductionSecondEngineer Presenter PrimaryMusician PrincipalMusicDirector ProductionAssistant "
        +"ProductionCompany ProductionCoordinator ProductionDepartment ProductionManager ProductionSecretary "
        +"ProjectEngineer Programmer ProgrammingEngineer ProgramProducer PropertyManager PublishingDirector Puppeteer "
        +"Pyrotechnician RecordingEngineer RecordingSecondEngineer RecordingSupervisor Redactor ReissueProducer "
        +"RemixedArtist Remixer RemixingEngineer RemixingSecondEngineer Repetiteur Researcher ResearchTeamHead "
        +"ResearchTeamMember Restager Rigger RightsControllerOnProduct Runner ScenicOperative ScientificAdvisor "
        +"ScriptSupervisor SecondAssistantCameraOperator SecondAssistantDirector SecondConductor SecondEngineer "
        +"SecondUnitDirector SeriesProducer SetDesigner SetDresser SignLanguageInterpreter Soloist SoundDesigner "
        +"SoundEditor SoundMixer SoundRecordist SoundSupervisor Speaker SpecialEffectsTechnician Sponsor "
        +"StageAssistantEngineer StageDirector StageEngineer StoryTeller StringArranger StringEngineer StringProducer "
        +"StringsDirector StudioConductor StudioMusician StudioPersonnel StudioProducer Stunts SubtitlesEditor "
        +"SubtitlesTranslator SupportingActor SurroundMixingEngineer SurroundMixingSecondEngineer SymphonicOrchestra "
        +"TapeOperator TechnicalDirector Tonmeister TrackingEngineer TrackingSecondEngineer TransfersAndSafetiesEngineer "
        +"TransfersAndSafetiesSecondEngineer TransportationManager TypeDesigner VideoDirector Videographer "
        +"VideoMusicalDirector VideoProducer VisionMixer VisualEditor VisualEffectsTechnician VocalArranger "
        +"VocalEditingEngineer VocalEditingSecondEngineer VocalEngineer Vocalist VocalSecondEngineer VocalProducer "
        +"VoiceActor Wardrobe ").trim().split(" ");

    /** The words of a role Deezer keys in lower case, `masteringsecondengineer` as `Mastering second engineer`; null for a key that is not a DDEX role. */
    static String role(String key){
        String code=null;for(String one:ROLES)if(one.equalsIgnoreCase(key)){code=one;break;}
        if(code==null)return null;
        StringBuilder words=new StringBuilder();
        for(int at=0;at<code.length();at++){
            char letter=code.charAt(at);
            // A word starts at a capital after a small letter, or at the last capital of an acronym that runs
            // into a word, as the A of `A+RAdministrator`.
            boolean starts=Character.isUpperCase(letter)&&at>0&&(Character.isLowerCase(code.charAt(at-1))
                ||(Character.isUpperCase(code.charAt(at-1))&&at+1<code.length()&&Character.isLowerCase(code.charAt(at+1))));
            if(starts)words.append(' ');words.append(letter);
        }
        // Every word after the first goes to lower case, but acronyms such as DJ and A+R stay.
        String[] parts=words.toString().split(" ");StringBuilder out=new StringBuilder();
        for(int i=0;i<parts.length;i++){
            boolean worded=false;for(int c=1;c<parts[i].length();c++)if(Character.isLowerCase(parts[i].charAt(c)))worded=true;
            if(i>0)out.append(' ');out.append(i>0&&worded?parts[i].toLowerCase(Locale.ROOT):parts[i]);
        }
        return out.toString();
    }
    /** Which part of the credits a role belongs under: the making of the recording, the writing, the playing, or neither. */
    static String section(String key){
        String k=key.toLowerCase(Locale.ROOT);
        for(String word:new String[]{"engineer","producer","mix","master","program","editor","studio","technician","operator","recording","tonmeister"})if(k.contains(word))return "production";
        for(String word:new String[]{"lyric","compos","author","arrang","adapter","librett","translat","writer"})if(k.contains(word))return "writing";
        for(String word:new String[]{"artist","vocal","perform","musician","orchestra","conductor","choir","chorus","soloist","band","ensemble","singer","actor","player","featur","narrator"})if(k.contains(word))return "performance";
        return k.equals("dj")||k.equals("mc")?"performance":"other";
    }
}
