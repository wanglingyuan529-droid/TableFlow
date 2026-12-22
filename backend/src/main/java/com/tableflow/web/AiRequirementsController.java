package com.tableflow.web;

import com.tableflow.ai.RequirementsInterpreter;
import com.tableflow.ai.RequirementsInterpreter.Draft;
import com.tableflow.ai.RequirementsInterpreter.Input;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/staff/ai")
public class AiRequirementsController {

    private final RequirementsInterpreter interpreter;

    public AiRequirementsController(RequirementsInterpreter interpreter) {
        this.interpreter = interpreter;
    }

    @PostMapping("/requirements")
    public Draft requirements(@RequestBody Input input) {
        return interpreter.interpret(input);
    }
}
