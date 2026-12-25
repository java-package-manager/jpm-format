package dev.jpm.format.inspections;

import java.util.List;

/**
 * IntelliJ's inspections that need every call in the project. The engine runs them over all files at once
 * ({@code ProjectRules}), as it does {@code UnusedDeclaration}; what is here names and documents them.
 */
public final class ProjectWide {
    public static final String SAME_PARAMETER_VALUE = "SameParameterValue";
    public static final String UNUSED_RETURN_VALUE = "UnusedReturnValue";
    public static final String EMPTY_METHOD = "EmptyMethod";

    private ProjectWide() {
    }

    static List<Inspection> all() {
        return List.of(new SameParameterValue(), new UnusedReturnValue(), new EmptyMethod());
    }

    static final class SameParameterValue extends Inspection {
        SameParameterValue() {
            super(
                    SAME_PARAMETER_VALUE,
                    "complexity",
                    Types.REQUIRED,
                    "A parameter that every call in the project passes the same literal or `static final` field, so it "
                            + "could be"
                            + " a constant. Reported from two calls on, for methods that are not `public`."
                            + " **Project-wide**, as [`UnusedDeclaration`](rules.md#unuseddeclaration): it skips the "
                            + "methods"
                            + " that rule skips, and those a method reference names."
            );
        }

        @Override
        protected void run(Scan s) {
        }
    }

    static final class UnusedReturnValue extends Inspection {
        UnusedReturnValue() {
            super(
                    UNUSED_RETURN_VALUE,
                    "complexity",
                    Types.REQUIRED,
                    "A method whose result no call in the project uses, so it could be `void`. Methods that return an"
                            + " object of their own class, for chains of calls, are left alone. **Project-wide**, as"
                            + " [`UnusedDeclaration`](rules.md#unuseddeclaration), whose exceptions it shares."
            );
        }

        @Override
        protected void run(Scan s) {
        }
    }

    static final class EmptyMethod extends Inspection {
        EmptyMethod() {
            super(
                    EMPTY_METHOD,
                    "complexity",
                    Types.REQUIRED,
                    "A method that does nothing: an empty one that is called, overrides nothing and that nothing "
                            + "overrides, an empty one"
                            + " that overrides an empty one, or one that only calls the method it overrides with the "
                            + "same"
                            + " arguments. A comment in the body says why and counts as code; methods that a method"
                            + " reference names are meant to do nothing. **Project-wide**, as"
                            + " [`UnusedDeclaration`](rules.md#unuseddeclaration), whose exceptions it shares."
            );
        }

        @Override
        protected void run(Scan s) {
        }
    }
}
