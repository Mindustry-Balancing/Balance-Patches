import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import arc.util.serialization.*;
import arc.util.serialization.Jval.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.mod.data.*;
import mindustry.net.Net;

import static mindustry.Vars.*;

/** Applies every patch the same way as Mindustry's PatcherTests, and fails if there are any warnings. */
public class CheckPatches{
    //only used by the balance patch menu, except for requiredPlanets, which would skip the patch here
    static final String[] ignoredFields = {"description", "author", "category", "priority", "requiredPlanets"};

    public static void main(String[] args){
        //copied from ApplicationTests#launchApplication
        new HeadlessApplication(new ApplicationCore(){
            @Override
            public void setup(){
                Core.settings.setDataDirectory(Fi.tempDirectory("mindustry"));
                headless = true;
                net = new Net(null);
                tree = new FileTree();
                Vars.init();
                world = new World();
                content.createBaseContent();
                add(logic = new Logic());
                add(netServer = new NetServer());
                content.init();
            }

            @Override
            public void init(){
                super.init();
                System.exit(checkAll(new Fi(args[0])) ? 0 : 1);
            }
        }, error -> {
            error.printStackTrace();
            System.exit(1);
        });
    }

    static boolean checkAll(Fi folder){
        Seq<Fi> files = folder.findAll(f -> DataAssetType.patch.extensions.contains(f.extension())).sort(Structs.comparing(Fi::path));
        int failed = 0;

        for(Fi file : files){
            Seq<String> errors = check(file.readString());
            if(errors.any()) failed++;
            else System.out.println("Passed: " + file.path());

            //shows up on the file in the PR
            for(String error : errors){
                System.out.println("::error file=" + file.path() + "::" + Strings.truncate(error, 500, "...").replace("%", "%25").replace("\r", "").replace("\n", "%0A"));
            }
        }

        System.out.println(files.size - failed + "/" + files.size + " patches passed.");
        return failed == 0;
    }

    static Seq<String> check(String patch){
        try{
            Jval json = Jval.read(patch);
            for(String field : new String[]{"name", "description", "author", "category"}) json.getString(field, "");
            json.getFloat("priority", 0f);
            for(String field : ignoredFields) json.remove(field);

            logic.reset();
            state.data.load(Seq.with(new PatchAsset(json.toString(Jformat.plain))));
            return state.data.getPatches().first().warnings;
        }catch(Throwable t){
            return Seq.with(Strings.getSimpleMessages(t));
        }
    }
}
